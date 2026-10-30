-- Handloft testers' deal (founder, Oct 30): only finished SELF-TEST days count (body.test_days), 15 different days
-- within 45 days of the code's first phone for Handloft; short of that by the deadline = the code stops in Handloft.
-- Moonbook is unchanged.
create or replace function public.handloft_test_days(p_code text) returns int
language sql stable security definer set search_path to '' as $$
  select count(distinct x.day)::int from public.reports r
    cross join lateral jsonb_array_elements_text(coalesce(r.body -> 'test_days', '[]'::jsonb)) x(day)
  where r.code = p_code and r.app = 'handloft' and x.day ~ '^\d{4}-\d{2}-\d{2}$'
$$;
create or replace function public.handloft_deadline(p_code text) returns timestamptz
language sql stable security definer set search_path to '' as $$
  select min(first_seen) + interval '45 days' from public.phones where code = p_code and app = 'handloft'
$$;
create or replace function public.handloft_lapsed(p_code text) returns boolean
language sql stable security definer set search_path to '' as $$
  select coalesce(now() > public.handloft_deadline(p_code), false) and public.handloft_test_days(p_code) < 15
$$;
revoke execute on function public.handloft_test_days(text), public.handloft_deadline(text), public.handloft_lapsed(text) from public, anon, authenticated;

create or replace function public.claim_code(p_code text, p_phone text, p_model text, p_app text default null::text)
 returns text language plpgsql security definer set search_path to '' as $function$
declare t public.testers; a text; lim int; n int;
begin
  a := coalesce(p_app, public.kithe_app(p_code));
  select * into t from public.testers where key = right(regexp_replace(upper(coalesce(p_code, '')), '[^A-Z0-9]', '', 'g'), 5);
  if not found or a is null then return 'unknown'; end if;
  if not t.active then return 'off'; end if;
  if a = 'handloft' and public.handloft_lapsed(t.code) then return 'off'; end if;
  if exists (select 1 from public.phones where code = t.code and app = a and phone_id = p_phone) then
    update public.phones set last_seen = now() where code = t.code and app = a and phone_id = p_phone;
    return 'ok';
  end if;
  select coalesce((select max_phones from public.settings where app = a), 1) into lim;
  select count(*) into n from public.phones where code = t.code and app = a;
  if n >= lim then return 'full'; end if;
  insert into public.phones (code, app, phone_id, model) values (t.code, a, left(p_phone, 64), left(coalesce(p_model, ''), 80));
  return 'ok';
end $function$;

create or replace function public.send_report(p_code text, p_phone text, p_app text, p_version text, p_kind text, p_body jsonb, p_note text)
 returns jsonb language plpgsql security definer set search_path to '' as $function$
declare t public.testers; latest text;
begin
  select * into t from public.testers where key = right(regexp_replace(upper(coalesce(p_code, '')), '[^A-Z0-9]', '', 'g'), 5);
  if not found or not exists (select 1 from public.phones where code = t.code and app = p_app and phone_id = p_phone) then
    return jsonb_build_object('ok', false, 'active', false);
  end if;
  select latest_version into latest from public.settings where app = p_app;
  if not t.active then return jsonb_build_object('ok', false, 'active', false, 'latest', latest); end if;
  if p_app = 'handloft' and public.handloft_lapsed(t.code) then return jsonb_build_object('ok', false, 'active', false, 'latest', latest); end if;
  if length(coalesce(p_body::text, '')) > 20000 or length(coalesce(p_note, '')) > 4000 then
    return jsonb_build_object('ok', false, 'active', true, 'latest', latest);
  end if;
  if (select count(*) from public.reports where code = t.code and phone_id = p_phone and created_at > now() - interval '1 day') >= 30 then
    return jsonb_build_object('ok', false, 'active', true, 'latest', latest);
  end if;
  insert into public.reports (code, phone_id, app, version, kind, body, note)
    values (t.code, left(p_phone, 64), left(p_app, 40), left(coalesce(p_version, ''), 20), left(coalesce(p_kind, 'daily'), 20), coalesce(p_body, '{}'::jsonb), coalesce(p_note, ''));
  update public.phones set last_seen = now() where code = t.code and app = p_app and phone_id = p_phone;
  if p_app = 'handloft' then
    return jsonb_build_object('ok', true, 'active', true, 'latest', latest,
      'test_days', public.handloft_test_days(t.code), 'deadline', to_char(public.handloft_deadline(t.code) at time zone 'America/Mexico_City', 'YYYY-MM-DD'));
  end if;
  return jsonb_build_object('ok', true, 'active', true, 'latest', latest);
end $function$;

-- the founder's view: for Handloft, days_used = self-test days; new last columns: test_deadline and lapsed
create or replace view public.tester_progress as
 WITH d AS (
         SELECT r.code, r.app, (x.day)::date AS day
           FROM public.reports r
             CROSS JOIN LATERAL jsonb_array_elements_text(COALESCE(r.body -> case when r.app = 'handloft' then 'test_days' else 'days_used' end, '[]'::jsonb)) x(day)
          WHERE x.day ~ '^\d{4}-\d{2}-\d{2}$'
        UNION
         SELECT r.code, r.app, ((r.created_at AT TIME ZONE 'America/Mexico_City'))::date
           FROM public.reports r
          WHERE r.kind = 'daily' AND r.app <> 'handloft' AND (r.body -> 'days_used') IS NULL
        )
 SELECT t.code,
    COALESCE(t.first_name, '') AS name,
    a.app,
    (SELECT count(DISTINCT d.day) FROM d WHERE d.code = t.code AND d.app = a.app) AS days_used,
    (SELECT min(d.day) FROM d WHERE d.code = t.code AND d.app = a.app) AS first_day,
    (SELECT max(d.day) FROM d WHERE d.code = t.code AND d.app = a.app) AS last_day,
    (EXISTS (SELECT 1 FROM public.reports r WHERE r.code = t.code AND r.app = a.app AND r.kind = 'feedback')) AS thoughts_sent,
    ((SELECT count(DISTINCT d.day) FROM d WHERE d.code = t.code AND d.app = a.app) >= 15
      AND EXISTS (SELECT 1 FROM public.reports r WHERE r.code = t.code AND r.app = a.app AND r.kind = 'feedback')) AS earned_free_app,
    t.active,
    case when a.app = 'handloft' then (public.handloft_deadline(t.code) at time zone 'America/Mexico_City')::date end AS test_deadline,
    (a.app = 'handloft' and public.handloft_lapsed(t.code)) AS lapsed
   FROM public.testers t
     JOIN (SELECT DISTINCT phones.code, phones.app FROM public.phones) a ON a.code = t.code
  ORDER BY a.app, 4 DESC;

-- and the newest tester version
update public.settings set latest_version = '0.74' where app = 'handloft';
