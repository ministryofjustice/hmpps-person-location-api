package uk.gov.justice.digital.hmpps.personlocationapi.service

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uk.gov.justice.digital.hmpps.personlocationapi.model.ArrivalType
import uk.gov.justice.digital.hmpps.personlocationapi.model.DepartureType
import uk.gov.justice.digital.hmpps.personlocationapi.model.PrisonArrival
import uk.gov.justice.digital.hmpps.personlocationapi.model.PrisonArrivals
import uk.gov.justice.digital.hmpps.personlocationapi.model.PrisonDeparture
import uk.gov.justice.digital.hmpps.personlocationapi.model.PrisonDepartures
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.PrisonStayRepository
import java.time.LocalDate

@Transactional(readOnly = true)
@Service
class RetrieveArrivalsAndDepartures(
  private val stayRepository: PrisonStayRepository,
) {
  fun arrivals(prisonCode: String, date: LocalDate): PrisonArrivals = stayRepository.findArrivalsOn(prisonCode, date)
    .sortedByDescending { it.arrivedAt }
    .map { PrisonArrival(it.personIdentifier, ArrivalType.valueOf(it.category), it.arrivedAt) }
    .let { PrisonArrivals(it) }

  fun departures(prisonCode: String, date: LocalDate): PrisonDepartures = stayRepository.findDeparturesOn(prisonCode, date)
    .sortedByDescending { it.departedAt }
    .map { PrisonDeparture(it.personIdentifier, DepartureType.valueOf(it.category), it.departedAt) }
    .let { PrisonDepartures(it) }
}
