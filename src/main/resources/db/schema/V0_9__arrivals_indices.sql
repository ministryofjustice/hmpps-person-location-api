create index if not exists idx_prison_stay_prison_arrived on prison_stay (prison_code, arrived_at) include (person_identifier, departed_at);
create index if not exists idx_prison_stay_person_arrived_departed on prison_stay (person_identifier, arrived_at desc, departed_at desc nulls last) include (prison_code);
drop index if exists idx_prison_stay_person;
create index if not exists idx_external_journey_dest_origin_concluded on external_journey (destination_prison_code, origin_prison_code, concluded_at) include (person_identifier, commenced_at);
