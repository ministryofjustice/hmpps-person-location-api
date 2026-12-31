package uk.gov.justice.digital.hmpps.personlocationapi.service

import com.sun.org.apache.xalan.internal.lib.ExsltDatetime.date
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uk.gov.justice.digital.hmpps.personlocationapi.model.ArrivalDepartureCounts
import uk.gov.justice.digital.hmpps.personlocationapi.model.PrisonArrivals
import uk.gov.justice.digital.hmpps.personlocationapi.model.PrisonDepartures
import uk.gov.justice.digital.hmpps.personlocationapi.model.asPrisonArrival
import uk.gov.justice.digital.hmpps.personlocationapi.model.asPrisonDeparture
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.Arrival
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.Departure
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.ExternalJourneyRepository
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.PrisonStayRepository
import java.time.LocalDate

@Transactional(readOnly = true)
@Service
class RetrieveArrivalsAndDepartures(
  private val stayRepository: PrisonStayRepository,
  private val journeyRepository: ExternalJourneyRepository,
) {
  fun arrivals(prisonCode: String, date: LocalDate): PrisonArrivals = stayRepository.findArrivalsOn(prisonCode, date)
    .sortedByDescending { it.arrivedAt }
    .map(Arrival::asPrisonArrival)
    .let { PrisonArrivals(it) }

  fun departures(prisonCode: String, date: LocalDate): PrisonDepartures = stayRepository.findDeparturesOn(prisonCode, date)
    .sortedByDescending { it.departedAt }
    .map(Departure::asPrisonDeparture)
    .let { PrisonDepartures(it) }

  fun currentCounts(prisonCode: String): ArrivalDepartureCounts {
    val now = LocalDate.now()
    val arrivals = stayRepository.findArrivalsOn(prisonCode, now)
    val departures = stayRepository.findDeparturesOn(prisonCode, now)
    val enRoute = journeyRepository.findEnRouteTo(prisonCode)
    return ArrivalDepartureCounts(arrivals.count(), departures.count(), enRoute.count())
  }
}
