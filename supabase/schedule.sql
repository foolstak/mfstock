-- Runs the send-report function every 15 minutes. The function itself sends the report once,
-- at 22:30 in REPORT_TIMEZONE, and tries again until midnight if the send fails.
--
-- Before running: replace YOUR-PROJECT-REF and YOUR-CRON-SECRET (the same value you gave
-- `supabase secrets set CRON_SECRET=...`).

create extension if not exists pg_cron;
create extension if not exists pg_net;

select vault.create_secret('https://YOUR-PROJECT-REF.supabase.co/functions/v1/send-report', 'report_url');
select vault.create_secret('YOUR-CRON-SECRET', 'cron_secret');

select cron.schedule(
  'stock-report',
  '*/15 * * * *',
  $$
  select net.http_post(
    url     := (select decrypted_secret from vault.decrypted_secrets where name = 'report_url'),
    headers := jsonb_build_object(
      'Content-Type', 'application/json',
      'x-cron-secret', (select decrypted_secret from vault.decrypted_secrets where name = 'cron_secret')
    ),
    body    := '{}'::jsonb
  );
  $$
);
