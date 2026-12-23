-- Tables and views of the A/B experiment component (PostgreSQL). Every statement is idempotent: installSchema runs them
-- at every start, and existing tables and data are left as they are.
--
-- experiments holds each experiment's definition and lifecycle as JSON (used when the host keeps definitions in the
-- database). experiment_shoppers holds who was put in which cohort and what they bought while it ran; the results are
-- computed from it. experiment_decisions is the decision log: one row per assignment decision.

create table if not exists experiments (id text primary key, seq bigint generated always as identity, body jsonb not null, updated_at timestamptz not null default now());

create table if not exists experiment_shoppers (
    experiment_id text not null,
    shopper_key text not null,
    cohort text not null check (cohort in ('TEST', 'CONTROL')),
    enrolled_at timestamptz not null,
    orders integer not null default 0,
    revenue numeric(16, 2) not null default 0,
    primary key (experiment_id, shopper_key)
);

create table if not exists experiment_decisions (
    id bigint generated always as identity primary key,
    decided_at timestamptz not null,
    experiment_id text not null,
    request_id text,
    context text,
    identifier_type text,
    identifier text,
    bucket integer,
    cohort text check (cohort in ('TEST', 'CONTROL')),
    outcome text not null,
    detail text
);

-- A decision table created by an older version may lack some of these columns; add the missing ones (existing rows are kept).
alter table experiment_decisions add column if not exists request_id text, add column if not exists context text, add column if not exists identifier_type text, add column if not exists identifier text, add column if not exists bucket integer, add column if not exists cohort text, add column if not exists detail text;

create index if not exists experiment_decisions_by_experiment on experiment_decisions (experiment_id, decided_at desc);
create index if not exists experiment_decisions_by_identifier on experiment_decisions (experiment_id, identifier);

-- One row per experiment with the status the admin console shows, worked out from what is stored: lifecycle DRAFT ->
-- DRAFT, STOPPED -> STOPPED; LAUNCHED -> SCHEDULED before startDate, COMPLETED after endDate, RUNNING in between (both
-- dates inclusive). "Today" is the database's ndc.timezone setting, defaulting to Asia/Kolkata.
create or replace view experiment_status as
select e.id,
       e.body ->> 'name' as name,
       e.body ->> 'lifecycle' as lifecycle,
       case
           when e.body ->> 'lifecycle' = 'DRAFT' then 'DRAFT'
           when e.body ->> 'lifecycle' = 'STOPPED' then 'STOPPED'
           when t.today < (e.body ->> 'startDate')::date then 'SCHEDULED'
           when t.today > (e.body ->> 'endDate')::date then 'COMPLETED'
           else 'RUNNING'
       end as status,
       (e.body ->> 'version')::integer as version,
       e.body ->> 'kind' as kind,
       e.body -> 'origins' as origins,
       e.body -> 'destinations' as destinations,
       (e.body ->> 'startDate')::date as start_date,
       (e.body ->> 'endDate')::date as end_date,
       (e.body ->> 'testPercent')::integer as test_percent,
       (e.body ->> 'discountPercent')::numeric as discount_percent,
       e.body ->> 'metric' as metric,
       (e.body ->> 'minimumEffectPercent')::numeric as minimum_effect_percent,
       (e.body ->> 'launchedAt')::timestamptz as launched_at,
       (e.body ->> 'stoppedAt')::timestamptz as stopped_at,
       coalesce(s.test_shoppers, 0) as test_shoppers,
       coalesce(s.control_shoppers, 0) as control_shoppers,
       e.updated_at,
       e.seq
from experiments e
cross join (select (now() at time zone coalesce(nullif(current_setting('ndc.timezone', true), ''), 'Asia/Kolkata'))::date as today) t
left join (select experiment_id,
                  count(*) filter (where cohort = 'TEST') as test_shoppers,
                  count(*) filter (where cohort = 'CONTROL') as control_shoppers
           from experiment_shoppers
           group by experiment_id) s on s.experiment_id = e.id;
