-- People log in with their own e-mail address, can be given sections, and can be deleted.
-- Run after 0001_init.sql in the Supabase SQL editor (or `supabase db push`).

-- Log in by e-mail: the old username logins (name@stock-app.local) keep working until
-- the admin changes them to a real address.
alter table public.profiles rename column username to email;
alter table public.profiles rename constraint profiles_username_key to profiles_email_key;

-- The sections each person works in. Empty means none in particular.
alter table public.profiles
  add column sections text[] not null default '{}'
  check (sections <@ array['KITCHEN', 'STALL', 'FOH', 'TOILETS']::text[]);

-- Deleting a person keeps their login records, just without the link to them.
alter table public.logins alter column uid drop not null;
alter table public.logins drop constraint logins_uid_fkey;
alter table public.logins
  add constraint logins_uid_fkey foreign key (uid) references public.profiles(id) on delete set null;
