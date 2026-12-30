package uk.gov.justice.digital.hmpps.personlocationapi.service

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uk.gov.justice.digital.hmpps.personlocationapi.model.ArrivalType
import uk.gov.justice.digital.hmpps.personlocationapi.model.PrisonArrival
import uk.gov.justice.digital.hmpps.personlocationapi.model.PrisonArrivals
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.PrisonStayRepository
import java.time.LocalDate

@Transactional(readOnly = true)
@Service
class RetrieveArrivals(private val stayRepository: PrisonStayRepository) {
  fun retrieveFor(prisonCode: String, date: LocalDate): PrisonArrivals = stayRepository.findArrivalsOn(prisonCode, date)
    .sortedByDescending { it.arrivedAt }
    .map { PrisonArrival(it.personIdentifier, ArrivalType.valueOf(it.category), it.arrivedAt) }
    .let { PrisonArrivals(it) }
}
