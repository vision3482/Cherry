-- ============================================================
-- Cherry Messenger — Supabase Schema (Free Tier Compatible)
-- Run this once in Supabase Dashboard -> SQL Editor -> New query -> Run
--
-- 이 스크립트는 여러 번 실행해도 안전합니다(idempotent).
--   · 테이블: if not exists
--   · 정책: drop policy if exists -> create policy
--   · 함수: create or replace
--   · 실시간 publication: 이미 들어 있으면 건너뜀
--
-- [중요] RLS 정책은 다른 테이블(room_members)을 직접 서브쿼리하면
-- "infinite recursion detected in policy" 오류가 나므로,
-- SECURITY DEFINER 헬퍼 함수(is_room_member / is_room_creator)로 검사합니다.
-- ============================================================

-- 1) Profiles (1 row per authenticated user)
create table if not exists public.profiles (
  id uuid primary key references auth.users(id) on delete cascade,
  display_name text not null,
  status_msg text default '',
  avatar_url text,
  phone_hash text unique, -- SHA-256 hex of normalized digits (never plaintext!)
  auto_friend boolean default false,
  created_at timestamptz default now(),
  updated_at timestamptz default now()
);

-- 2) Friendships
create table if not exists public.friendships (
  user_id uuid not null references public.profiles(id) on delete cascade,
  friend_id uuid not null references public.profiles(id) on delete cascade,
  source text default 'manual', -- 'manual' | 'contact_auto' | 'contact_recommended'
  created_at timestamptz default now(),
  primary key (user_id, friend_id),
  check (user_id <> friend_id)
);

-- 3) Chat rooms
create table if not exists public.rooms (
  id uuid primary key default gen_random_uuid(),
  name text,
  is_group boolean default false,
  created_by uuid references public.profiles(id) on delete set null,
  created_at timestamptz default now()
);

-- 4) Room membership
create table if not exists public.room_members (
  room_id uuid not null references public.rooms(id) on delete cascade,
  user_id uuid not null references public.profiles(id) on delete cascade,
  last_read_at timestamptz default now(),
  joined_at timestamptz default now(),
  primary key (room_id, user_id)
);

-- 5) Messages
create table if not exists public.messages (
  id uuid primary key default gen_random_uuid(),
  room_id uuid not null references public.rooms(id) on delete cascade,
  sender_id uuid not null references public.profiles(id) on delete cascade,
  kind text not null default 'text', -- 'text' | 'image' | 'sticker'
  body text not null default '',
  created_at timestamptz default now()
);

create index if not exists idx_messages_room_created on public.messages(room_id, created_at desc);
create index if not exists idx_profiles_phone_hash on public.profiles(phone_hash);

-- ============================================================
-- RLS helper functions (SECURITY DEFINER — RLS 우회로 재귀 방지)
-- ============================================================
create or replace function public.is_room_member(p_room uuid)
returns boolean
language sql
stable
security definer
set search_path = public
as $$
  select exists (
    select 1 from public.room_members rm
    where rm.room_id = p_room and rm.user_id = auth.uid()
  );
$$;

create or replace function public.is_room_creator(p_room uuid)
returns boolean
language sql
stable
security definer
set search_path = public
as $$
  select exists (
    select 1 from public.rooms r
    where r.id = p_room and r.created_by = auth.uid()
  );
$$;

revoke all on function public.is_room_member(uuid) from public;
revoke all on function public.is_room_creator(uuid) from public;
grant execute on function public.is_room_member(uuid) to authenticated;
grant execute on function public.is_room_creator(uuid) to authenticated;

-- ============================================================
-- Row Level Security (RLS)
-- ============================================================
alter table public.profiles enable row level security;
alter table public.friendships enable row level security;
alter table public.rooms enable row level security;
alter table public.room_members enable row level security;
alter table public.messages enable row level security;

-- profiles: authenticated users can read public display fields; write only own row
drop policy if exists "profiles_read_authenticated" on public.profiles;
create policy "profiles_read_authenticated" on public.profiles
  for select to authenticated using (true);

drop policy if exists "profiles_insert_own" on public.profiles;
create policy "profiles_insert_own" on public.profiles
  for insert to authenticated with check (auth.uid() = id);

drop policy if exists "profiles_update_own" on public.profiles;
create policy "profiles_update_own" on public.profiles
  for update to authenticated using (auth.uid() = id) with check (auth.uid() = id);

-- friendships: users manage only their own rows
drop policy if exists "friendships_select_own" on public.friendships;
create policy "friendships_select_own" on public.friendships
  for select to authenticated using (auth.uid() = user_id);

drop policy if exists "friendships_insert_own" on public.friendships;
create policy "friendships_insert_own" on public.friendships
  for insert to authenticated with check (auth.uid() = user_id);

drop policy if exists "friendships_delete_own" on public.friendships;
create policy "friendships_delete_own" on public.friendships
  for delete to authenticated using (auth.uid() = user_id);

-- rooms: visible only to members
drop policy if exists "rooms_select_member" on public.rooms;
create policy "rooms_select_member" on public.rooms
  for select to authenticated using (public.is_room_member(id));

drop policy if exists "rooms_insert_authenticated" on public.rooms;
create policy "rooms_insert_authenticated" on public.rooms
  for insert to authenticated with check (auth.uid() = created_by);

-- room members: visible to members of the same room
drop policy if exists "room_members_select_same_room" on public.room_members;
create policy "room_members_select_same_room" on public.room_members
  for select to authenticated using (
    user_id = auth.uid() or public.is_room_member(room_id)
  );

drop policy if exists "room_members_insert_self_or_creator" on public.room_members;
create policy "room_members_insert_self_or_creator" on public.room_members
  for insert to authenticated with check (
    user_id = auth.uid() or public.is_room_creator(room_id)
  );

drop policy if exists "room_members_update_own" on public.room_members;
create policy "room_members_update_own" on public.room_members
  for update to authenticated using (user_id = auth.uid()) with check (user_id = auth.uid());

-- messages: members can read and send
drop policy if exists "messages_select_member" on public.messages;
create policy "messages_select_member" on public.messages
  for select to authenticated using (public.is_room_member(room_id));

drop policy if exists "messages_insert_member" on public.messages;
create policy "messages_insert_member" on public.messages
  for insert to authenticated with check (
    sender_id = auth.uid() and public.is_room_member(room_id)
  );

-- ============================================================
-- Privileges
--   phone_hash(전화번호 해시)는 다른 사용자에게 노출하지 않는다.
--   authenticated 는 profiles 의 표시용 컬럼만 SELECT 할 수 있다.
--   (match_contact_hashes RPC 는 SECURITY DEFINER 라 해시 비교만 대신 해 준다)
-- ============================================================
revoke all on public.profiles from anon;
revoke all on public.friendships from anon;
revoke all on public.rooms from anon;
revoke all on public.room_members from anon;
revoke all on public.messages from anon;

revoke all on public.profiles from authenticated;
grant select (id, display_name, status_msg, avatar_url, auto_friend, created_at, updated_at)
  on public.profiles to authenticated;
grant insert (id, display_name, status_msg, avatar_url, phone_hash, auto_friend, created_at, updated_at)
  on public.profiles to authenticated;
grant update (display_name, status_msg, avatar_url, phone_hash, auto_friend, updated_at)
  on public.profiles to authenticated;

grant select, insert, update, delete on public.friendships to authenticated;
grant select, insert on public.rooms to authenticated;
grant select, insert, update on public.room_members to authenticated;
grant select, insert on public.messages to authenticated;

-- ============================================================
-- Contact Hash Matching RPC (never exposes plaintext phone numbers)
-- ============================================================
create or replace function public.match_contact_hashes(hashes text[])
returns table (
  id uuid,
  display_name text,
  status_msg text,
  avatar_url text
)
language sql
stable
security definer
set search_path = public
as $$
  select p.id, p.display_name, p.status_msg, p.avatar_url
  from public.profiles p
  where p.phone_hash is not null
    and p.phone_hash = any(hashes)
    and p.id <> auth.uid();
$$;

revoke all on function public.match_contact_hashes(text[]) from public;
grant execute on function public.match_contact_hashes(text[]) to authenticated;

-- Helper: get or create a 1:1 DM room between auth.uid() and target_user_id
create or replace function public.get_or_create_dm(target_user_id uuid)
returns uuid
language plpgsql
security definer
set search_path = public
as $$
declare
  existing_room uuid;
  new_room uuid;
begin
  if target_user_id is null or target_user_id = auth.uid() then
    raise exception 'invalid target_user_id';
  end if;

  select rm1.room_id into existing_room
  from public.room_members rm1
  join public.room_members rm2 on rm1.room_id = rm2.room_id
  join public.rooms r on r.id = rm1.room_id
  where r.is_group = false
    and rm1.user_id = auth.uid()
    and rm2.user_id = target_user_id
  limit 1;

  if existing_room is not null then
    return existing_room;
  end if;

  insert into public.rooms (name, is_group, created_by)
  values (null, false, auth.uid())
  returning id into new_room;

  insert into public.room_members (room_id, user_id)
  values (new_room, auth.uid()), (new_room, target_user_id);

  return new_room;
end;
$$;

revoke all on function public.get_or_create_dm(uuid) from public;
grant execute on function public.get_or_create_dm(uuid) to authenticated;

-- Enable Realtime on messages & friendships (idempotent)
do $$
begin
  if exists (select 1 from pg_publication where pubname = 'supabase_realtime') then
    if not exists (
      select 1 from pg_publication_tables
      where pubname = 'supabase_realtime' and schemaname = 'public' and tablename = 'messages'
    ) then
      alter publication supabase_realtime add table public.messages;
    end if;
    if not exists (
      select 1 from pg_publication_tables
      where pubname = 'supabase_realtime' and schemaname = 'public' and tablename = 'friendships'
    ) then
      alter publication supabase_realtime add table public.friendships;
    end if;
  end if;
end $$;

-- ============================================================
-- Cherry v1.3 — 메시지 삭제 · 대화방 나가기/이름 변경 · 단체방 · 계정 탈퇴
--   (이 섹션도 여러 번 실행해도 안전합니다)
-- ============================================================

-- 1) 내가 보낸 메시지 삭제 (DELETE /rest/v1/messages?id=eq.{id})
drop policy if exists "messages_delete_own" on public.messages;
create policy "messages_delete_own" on public.messages
  for delete to authenticated using (sender_id = auth.uid());
grant delete on public.messages to authenticated;

-- 2) 대화방 나가기 — 본인 멤버십 행 삭제 (DELETE /rest/v1/room_members)
drop policy if exists "room_members_delete_own" on public.room_members;
create policy "room_members_delete_own" on public.room_members
  for delete to authenticated using (user_id = auth.uid());
grant delete on public.room_members to authenticated;

-- 3) 단체방 이름 변경 — 방을 만든 사람만 (PATCH /rest/v1/rooms?id=eq.{id})
drop policy if exists "rooms_update_creator" on public.rooms;
create policy "rooms_update_creator" on public.rooms
  for update to authenticated using (created_by = auth.uid()) with check (created_by = auth.uid());
grant update (name) on public.rooms to authenticated;

-- 4) 계정 탈퇴 — 본인 프로필 행만 삭제 가능 (DELETE /rest/v1/profiles?id=eq.{uid})
drop policy if exists "profiles_delete_own" on public.profiles;
create policy "profiles_delete_own" on public.profiles
  for delete to authenticated using (auth.uid() = id);
grant delete on public.profiles to authenticated;

-- 5) 단체방 생성 RPC (나를 포함해 3명 이상) — SECURITY DEFINER
create or replace function public.create_group_room(p_name text, p_member_ids uuid[])
returns uuid
language plpgsql
security definer
set search_path = public
as $$
declare
  me uuid := auth.uid();
  new_room uuid;
  uid uuid;
  ids uuid[];
begin
  if me is null then
    raise exception 'not authenticated';
  end if;
  select array_agg(distinct m) into ids
  from unnest(coalesce(p_member_ids, array[]::uuid[])) as m
  where m is not null and m <> me;
  if ids is null or array_length(ids, 1) < 2 then
    raise exception '그룹방은 나를 포함해 3명 이상이어야 해요';
  end if;
  if (select count(*) from public.profiles p where p.id = any(ids)) <> array_length(ids, 1) then
    raise exception 'invalid member id';
  end if;

  insert into public.rooms (name, is_group, created_by)
  values (nullif(trim(coalesce(p_name, '')), ''), true, me)
  returning id into new_room;

  insert into public.room_members (room_id, user_id)
  values (new_room, me);
  foreach uid in array ids loop
    insert into public.room_members (room_id, user_id)
    values (new_room, uid)
    on conflict do nothing;
  end loop;

  return new_room;
end;
$$;

-- 6) 단체방에 친구 초대 RPC — 방 멤버만 호출 가능
create or replace function public.add_room_members(p_room uuid, p_member_ids uuid[])
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
  me uuid := auth.uid();
  uid uuid;
  ids uuid[];
begin
  if me is null then
    raise exception 'not authenticated';
  end if;
  if not exists (select 1 from public.room_members rm where rm.room_id = p_room and rm.user_id = me) then
    raise exception 'not a room member';
  end if;
  if not exists (select 1 from public.rooms r where r.id = p_room and r.is_group = true) then
    raise exception 'not a group room';
  end if;
  select array_agg(distinct m) into ids
  from unnest(coalesce(p_member_ids, array[]::uuid[])) as m
  where m is not null and m <> me;
  if ids is null then
    return;
  end if;
  if (select count(*) from public.profiles p where p.id = any(ids)) <> array_length(ids, 1) then
    raise exception 'invalid member id';
  end if;
  foreach uid in array ids loop
    insert into public.room_members (room_id, user_id)
    values (p_room, uid)
    on conflict do nothing;
  end loop;
end;
$$;

revoke all on function public.create_group_room(text, uuid[]) from public;
revoke all on function public.add_room_members(uuid, uuid[]) from public;
grant execute on function public.create_group_room(text, uuid[]) to authenticated;
grant execute on function public.add_room_members(uuid, uuid[]) to authenticated;
