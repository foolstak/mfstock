-- Stock Keeper database. Run once in the Supabase SQL editor (or `supabase db push`).

-- ------------------------------------------------------------------ tables

create table public.profiles (
  id          uuid primary key references auth.users(id) on delete cascade,
  name        text not null,
  username    text not null unique,
  role        text not null check (role in ('STAFF', 'MANAGER', 'ADMIN')),
  active      boolean not null default true,
  created_at  timestamptz not null default now()
);

create table public.items (
  id          uuid primary key default gen_random_uuid(),
  name        text not null check (length(trim(name)) > 0),
  area        text not null check (area in ('KITCHEN', 'STALL', 'FOH', 'TOILETS')),
  category    text check (category in ('RAW', 'PREMADE')),
  source      text not null check (source in ('FRANCHISOR', 'ONSITE')),
  unit        text not null check (length(trim(unit)) > 0),
  min_qty     numeric not null default 0 check (min_qty >= 0),
  active      boolean not null default true,
  updated_at  timestamptz not null default now(),
  -- Kitchen and Stall items are raw or premade; FOH and Toilets items are neither.
  check ((area in ('KITCHEN', 'STALL')) = (category is not null))
);

-- The latest count of each item. Changed only through save_stock().
create table public.stock (
  item_id          uuid primary key references public.items(id) on delete cascade,
  batches          jsonb not null default '[]',   -- [{qty, use_by: 'yyyy-mm-dd' | null, source}]
  total_qty        numeric not null default 0,
  updated_by       uuid references public.profiles(id) on delete set null,
  updated_by_name  text,
  updated_at       timestamptz not null default now(),
  version          bigint not null default 0
);

-- Every count ever saved, for predicting orders later.
create table public.stock_history (
  id               bigint generated always as identity primary key,
  item_id          uuid references public.items(id) on delete set null,
  item_name        text not null,
  unit             text not null,
  area             text not null,
  category         text,
  batches          jsonb not null,
  total_qty        numeric not null,
  updated_by       uuid references public.profiles(id) on delete set null,
  updated_by_name  text not null,
  updated_at       timestamptz not null default now()
);
create index stock_history_item_time on public.stock_history (item_id, updated_at);

-- Who logged in, when and on which device.
create table public.logins (
  id      bigint generated always as identity primary key,
  uid     uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  name    text not null,
  device  text,
  at      timestamptz not null default now()
);

create table public.settings (
  id                 int primary key default 1 check (id = 1),
  restaurant_name    text not null default '',
  whatsapp_group_id  text not null default '',
  whatsapp_enabled   boolean not null default false
);
insert into public.settings default values;

-- Each night's report as sent to WhatsApp (written by the send-report function).
create table public.reports (
  day      date primary key,
  text     text not null,
  status   text not null,
  error    text,
  trigger  text,
  at       timestamptz not null default now()
);

-- Server-only bookkeeping (first-admin setup).
create table public.app_meta (
  key    text primary key,
  value  text,
  at     timestamptz not null default now()
);

-- ------------------------------------------------------------------ access rules

-- The caller's role, or null if they have no active profile.
create function public.my_role() returns text
language sql stable security definer set search_path = public as $$
  select role from public.profiles where id = auth.uid() and active
$$;

alter table public.profiles      enable row level security;
alter table public.items         enable row level security;
alter table public.stock         enable row level security;
alter table public.stock_history enable row level security;
alter table public.logins        enable row level security;
alter table public.settings      enable row level security;
alter table public.reports       enable row level security;
alter table public.app_meta      enable row level security;

-- People: everyone active sees the staff list; changes go through the admin-users function.
create policy profiles_read on public.profiles for select to authenticated
  using (public.my_role() is not null or id = auth.uid());

-- Items: everyone reads, only the admin sets them up.
create policy items_read  on public.items for select to authenticated using (public.my_role() is not null);
create policy items_add   on public.items for insert to authenticated with check (public.my_role() = 'ADMIN');
create policy items_edit  on public.items for update to authenticated
  using (public.my_role() = 'ADMIN') with check (public.my_role() = 'ADMIN');

-- Stock: everyone reads; writes only through save_stock().
create policy stock_read on public.stock for select to authenticated using (public.my_role() is not null);

create policy history_read on public.stock_history for select to authenticated
  using (public.my_role() in ('MANAGER', 'ADMIN'));

create policy logins_read on public.logins for select to authenticated
  using (public.my_role() in ('MANAGER', 'ADMIN'));
create policy logins_add on public.logins for insert to authenticated
  with check (public.my_role() is not null and uid = auth.uid());

create policy settings_read on public.settings for select to authenticated using (public.my_role() is not null);
create policy settings_edit on public.settings for update to authenticated
  using (public.my_role() = 'ADMIN') with check (public.my_role() = 'ADMIN');

create policy reports_read on public.reports for select to authenticated
  using (public.my_role() in ('MANAGER', 'ADMIN'));

-- ------------------------------------------------------------------ saving a count

-- Replaces an item's count. Raises 'CONFLICT:<name>' when someone else saved the item after
-- the caller loaded it (p_expected_version), so nobody's count is overwritten unseen.
create function public.save_stock(p_item_id uuid, p_batches jsonb, p_expected_version bigint)
returns bigint
language plpgsql security definer set search_path = public as $$
declare
  v_me       public.profiles%rowtype;
  v_item     public.items%rowtype;
  v_current  public.stock%rowtype;
  v_total    numeric;
  v_version  bigint;
begin
  select * into v_me from public.profiles where id = auth.uid() and active;
  if not found then
    raise exception 'You are not allowed to do that.' using errcode = '42501';
  end if;

  select * into v_item from public.items where id = p_item_id;
  if not found then
    raise exception 'This item no longer exists.';
  end if;

  if jsonb_typeof(p_batches) <> 'array' or exists (
    select 1 from jsonb_array_elements(p_batches) b
    where jsonb_typeof(b -> 'qty') <> 'number'
       or (b ->> 'qty')::numeric < 0
       or coalesce(b ->> 'source', '') not in ('FRANCHISOR', 'ONSITE')
       or (b ->> 'use_by' is not null and b ->> 'use_by' !~ '^\d{4}-\d{2}-\d{2}$')
  ) then
    raise exception 'Invalid stock lines.';
  end if;
  select coalesce(sum((b ->> 'qty')::numeric), 0) into v_total from jsonb_array_elements(p_batches) b;

  -- Make sure the row exists, then lock it so two saves of the same item queue up.
  insert into public.stock (item_id) values (p_item_id) on conflict do nothing;
  select * into v_current from public.stock where item_id = p_item_id for update;

  if v_current.version <> p_expected_version then
    raise exception 'CONFLICT:%', coalesce(v_current.updated_by_name, 'Someone');
  end if;

  v_version := v_current.version + 1;
  update public.stock
     set batches = p_batches, total_qty = v_total,
         updated_by = v_me.id, updated_by_name = v_me.name,
         updated_at = now(), version = v_version
   where item_id = p_item_id;

  insert into public.stock_history
    (item_id, item_name, unit, area, category, batches, total_qty, updated_by, updated_by_name)
  values
    (p_item_id, v_item.name, v_item.unit, v_item.area, v_item.category, p_batches, v_total, v_me.id, v_me.name);

  return v_version;
end
$$;

revoke execute on function public.save_stock(uuid, jsonb, bigint) from public, anon;
grant execute on function public.save_stock(uuid, jsonb, bigint) to authenticated;
revoke execute on function public.my_role() from anon;

-- ------------------------------------------------------------------ live updates

alter publication supabase_realtime add table public.profiles, public.items, public.stock, public.settings;
