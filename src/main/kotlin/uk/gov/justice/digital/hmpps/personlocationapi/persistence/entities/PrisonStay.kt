package uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.Version
import jakarta.validation.constraints.Size
import org.hibernate.annotations.JdbcType
import org.hibernate.dialect.type.PostgreSQLEnumJdbcType
import org.springframework.beans.factory.annotation.Value
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.IdGenerator.newUuid
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.Identifiable
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.TargetStay
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.values.MovementReason
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

@Entity
@Table(name = "prison_stay")
final class PrisonStay(
  personIdentifier: String,
  prisonCode: String,
  status: Status,
  arrivedAt: LocalDateTime,
  departedAt: LocalDateTime?,
  id: UUID = newUuid(),
) : Identifiable {
  @Id
  @Column(name = "id", nullable = false)
  override var id: UUID = id
    private set

  @Version
  @Column(name = "version", nullable = false)
  override var version: Int? = null
    private set

  @Size(max = 7)
  @Column(name = "person_identifier", nullable = false, length = 7)
  var personIdentifier: String = personIdentifier
    private set

  @Size(max = 6)
  @Column(name = "prison_code", nullable = false, length = 6)
  var prisonCode: String = prisonCode
    private set

  @JdbcType(PostgreSQLEnumJdbcType::class)
  @Column(name = "status", columnDefinition = "prison_stay_status", nullable = false)
  var status: Status = status
    private set

  @Column(name = "arrived_at", nullable = false)
  var arrivedAt: LocalDateTime = arrivedAt
    private set

  @Column(name = "departed_at")
  var departedAt: LocalDateTime? = departedAt
    private set

  fun matchTarget(target: TargetStay) {
    prisonCode = target.prisonCode
    status = target.status
    arrivedAt = target.arrivedAt
    departedAt = target.departedAt
  }

  enum class Status { RESIDENT, IN_TRANSIT_EXTERNAL, TRANSFERRED_OUT, RELEASED }
}

interface PrisonStayRepository : JpaRepository<PrisonStay, UUID> {
  fun findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier: String): List<PrisonStay>
  fun deleteAllByPersonIdentifier(personIdentifier: String)

  @Query(
    """
    select ps from PrisonStay ps
    where ps.personIdentifier = :personIdentifier
      and (ps.departedAt is null or ps.departedAt >= :cutoff)
    order by ps.arrivedAt asc
    """,
  )
  fun findActiveOrAfterCutoff(personIdentifier: String, cutoff: LocalDateTime): List<PrisonStay>

  @Query(
    """
    select ps from PrisonStay ps
    where ps.personIdentifier = :personIdentifier
    order by ps.arrivedAt desc
    limit 1
  """,
  )
  fun findMostRecentFor(personIdentifier: String): PrisonStay?

  @Query(
    """
    select
    ce.commenced_at as "episodeCommencedAt",
    ce.concluded_at as "episodeConcludedAt",
    ps.prison_code as "prisonCode",
    ps.arrived_at as "arrivedAt",
    ps.departed_at as "departedAt",
    arr.reason as "arrivedReason",
    dep.reason as "departedReason"
    from prison_stay ps
         join custodial_episode ce on ce.person_identifier = ps.person_identifier and ce.period @> ps.period
         join movement_interval arr on arr.person_identifier = ps.person_identifier and arr.valid_from = ps.arrived_at
         left join movement_interval dep on dep.person_identifier = ps.person_identifier and dep.valid_from = ps.departed_at
    where ps.person_identifier = :personIdentifier
    order by ps.arrived_at;
    """,
    nativeQuery = true,
  )
  fun findAllByPersonIdentifierWithReasons(personIdentifier: String): List<StayWithReasons>

  @Query(
    """
      with stays_on_date as (select ps.person_identifier,
                              ps.prison_code,
                              ps.arrived_at,
                              ps.departed_at,
                              ce.period as episode_period
                       from prison_stay ps
                                join custodial_episode ce
                                     on ce.person_identifier = ps.person_identifier and ce.period @> ps.arrived_at
                       where ps.prison_code = :prisonCode
                         and ps.arrived_at >= cast(:date as timestamp)
                         and ps.arrived_at < cast(:date as timestamp) + interval '1 day'),
           classified_stays as (select s.person_identifier,
                                       s.arrived_at,
                                       case
                                           when prev.prison_code is not null
                                               and prev.prison_code <> s.prison_code then 'TRANSFER'
                                           when prev.prison_code is not null
                                               and prev.prison_code = s.prison_code then 'RETURN'
                                           else 'ADMISSION'
                                           end as category
                                from stays_on_date s
                                         left join lateral (
                                    select ps_prev.prison_code
                                    from prison_stay ps_prev
                                    where ps_prev.person_identifier = s.person_identifier
                                      and ps_prev.arrived_at < s.arrived_at
                                      and ps_prev.arrived_at >= lower(s.episode_period)
                                    order by ps_prev.arrived_at desc, ps_prev.departed_at desc nulls last
                                    limit 1
                                    ) prev on true)
      select person_identifier,
             arrived_at,
             category
      from classified_stays
      
      union
      
      select ej.person_identifier,
             ej.concluded_at,
             case when ej.type = 'COURT_APPEARANCE' then 'COURT_RETURN'
                  when ej.type = 'TEMPORARY_ABSENCE' then 'TAP_RETURN'
                  else 'RETURN' end
      from external_journey ej
      where ej.destination_prison_code = :prisonCode
        and ej.concluded_at >= cast(:date as timestamp)
        and ej.concluded_at < cast(:date as timestamp) + interval '1 day'
        and ej.destination_prison_code = ej.origin_prison_code;
    """,
    nativeQuery = true,
  )
  fun findArrivalsOn(prisonCode: String, date: LocalDate): List<Arrival>

  @Query(
    """
        select ps.person_identifier,
               ps.departed_at,
               case
                   when ps.status = 'TRANSFERRED_OUT' then 'TRANSFER'
                   else 'RELEASE'
                   end as category
        from prison_stay ps
        where ps.prison_code = :prisonCode
          and ps.departed_at >= cast(:date as timestamp)
          and ps.departed_at < cast(:date as timestamp) + interval '1 day'
          and not exists (select 1
                  from external_journey ej
                  where ej.person_identifier = ps.person_identifier
                    and ej.origin_prison_code = ps.prison_code
                    and ej.type in ('COURT_APPEARANCE', 'TEMPORARY_ABSENCE')
                    and ps.departed_at = ej.concluded_at)
        
        union all
        
        select ej.person_identifier,
               ej.commenced_at,
               case
                   when ej.type = 'COURT_APPEARANCE' then 'COURT_DEPARTURE'
                   when ej.type = 'TEMPORARY_ABSENCE' then 'TAP_DEPARTURE'
                   end as category
        from external_journey ej
        where ej.origin_prison_code = :prisonCode
          and ej.type in ('COURT_APPEARANCE', 'TEMPORARY_ABSENCE')
          and ej.commenced_at >= cast(:date as timestamp)
          and ej.commenced_at < cast(:date as timestamp) + interval '1 day';
    """,
    nativeQuery = true,
  )
  fun findDeparturesOn(prisonCode: String, date: LocalDate): List<Departure>
}

fun PrisonStayRepository.findActiveOrAfter(personIdentifier: String, cutoff: LocalDateTime?) = cutoff?.let {
  findActiveOrAfterCutoff(personIdentifier, it)
} ?: findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)

interface StayWithReasons {
  val episodeCommencedAt: LocalDateTime
  val episodeConcludedAt: LocalDateTime?
  val prisonCode: String
  val arrivedAt: LocalDateTime
  val departedAt: LocalDateTime?

  @get:Value("#{@jacksonJsonMapper.readValue(target.arrivedReason, T(uk.gov.justice.digital.hmpps.personlocationapi.persistence.values.MovementReason))}")
  val arrivedReason: MovementReason

  @get:Value("#{@jacksonJsonMapper.readValue(target.departedReason, T(uk.gov.justice.digital.hmpps.personlocationapi.persistence.values.MovementReason))}")
  val departedReason: MovementReason?
}

data class Arrival(val personIdentifier: String, val arrivedAt: LocalDateTime, val category: String)

data class Departure(val personIdentifier: String, val departedAt: LocalDateTime, val category: String)
