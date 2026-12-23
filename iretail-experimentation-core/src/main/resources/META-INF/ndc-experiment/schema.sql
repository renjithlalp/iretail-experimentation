-- Tables used by ndc-experiment (PostgreSQL). ndc-offer-design creates them with its Flyway-style migrations
-- V23__experiments.sql, V24__experiment_status_view.sql and V25__experiment_decisions.sql; this file gathers them for any
-- other host. The experiments table is only needed when the host keeps definitions in a DB-backed Map (see
-- ExperimentService.Builder#experiments); experiment_shoppers and experiment_decisions are used through SqlClient.

-- ===== V23__experiments.sql =====
-- V23: pricing A/B experiments (admin: Offer Management > System > A/B experiments).
-- experiments holds each experiment's definition and lifecycle as JSON, like the other admin-edited tables.
-- experiment_shoppers holds who was put in which cohort, and what they bought while the experiment ran; the results
-- (revenue per shopper, conversion, lift) are computed from it.

create table experiments (id text primary key, seq bigint generated always as identity, body jsonb not null, updated_at timestamptz not null default now());


create table experiment_shoppers (
    experiment_id text not null,
    shopper_key text not null,
    cohort text not null check (cohort in ('TEST', 'CONTROL')),
    enrolled_at timestamptz not null,
    orders integer not null default 0,
    revenue numeric(16, 2) not null default 0,
    primary key (experiment_id, shopper_key)
);

-- ===== V24__experiment_status_view.sql =====
-- V24: experiment_status, one row per A/B experiment with the status the admin console shows, for SQL reports.
-- Nothing is stored twice: the status is worked out from what is stored, by the same rule as Experiment.status(today):
--   lifecycle DRAFT -> DRAFT, STOPPED -> STOPPED; LAUNCHED -> SCHEDULED before startDate, COMPLETED after endDate,
--   RUNNING in between (both dates inclusive).
-- "Today" is taken in the application's time zone. It defaults to Asia/Kolkata, the default of NDC_TIMEZONE; when the
-- server runs with another NDC_TIMEZONE, set the same zone for the database once:
--   alter database <name> set ndc.timezone = 'UTC';
-- test_shoppers / control_shoppers count the shoppers enrolled in each cohort (zero for a draft).

create view experiment_status as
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

-- ===== V25__experiment_decisions.sql =====
-- V25: the experiment decision log. One row per assignment decision (one per experiment per search that is eligible),
-- so every cohort a customer was given can be traced: which identifier the fallback hierarchy picked, the bucket it
-- hashed to with the experiment's salt, the cohort, and whether the enrolment was new.

create table experiment_decisions (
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

create index experiment_decisions_by_experiment on experiment_decisions (experiment_id, decided_at desc);
create index experiment_decisions_by_identifier on experiment_decisions (experiment_id, identifier);

