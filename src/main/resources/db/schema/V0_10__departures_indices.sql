create index if not exists idx_prison_stay_prison_departed on prison_stay (prison_code, departed_at)
    include (person_identifier, status) where departed_at is not null;
create index if not exists idx_external_journey_origin_commenced on external_journey (origin_prison_code, commenced_at)
    include (person_identifier, type) where type in ('COURT_APPEARANCE', 'TEMPORARY_ABSENCE');