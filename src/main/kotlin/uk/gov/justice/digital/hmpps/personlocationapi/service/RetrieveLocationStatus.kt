package uk.gov.justice.digital.hmpps.personlocationapi.service

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uk.gov.justice.digital.hmpps.personlocationapi.model.PersonLocationPrison
import uk.gov.justice.digital.hmpps.personlocationapi.model.PersonLocationStatus
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.CustodialEpisode
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.CustodialEpisodeRepository
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.PrisonStay
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.PrisonStayRepository

@Transactional(readOnly = true)
@Service
class RetrieveLocationStatus(
  private val episodeRepository: CustodialEpisodeRepository,
  private val stayRepository: PrisonStayRepository,
) {
  fun forPerson(personIdentifier: String): PersonLocationStatus {
    val currentEpisode = episodeRepository.findMostRecentFor(personIdentifier).firstOrNull()
    val ual = currentEpisode?.status == CustodialEpisode.Status.UNLAWFULLY_AT_LARGE
    val personInCustody = currentEpisode?.isInCustody() ?: false
    val stay = if (personInCustody || ual) stayRepository.findMostRecentFor(personIdentifier) else null
    return PersonLocationStatus(
      personInCustody,
      ual,
      stay?.status in listOf(PrisonStay.Status.IN_TRANSIT_EXTERNAL, PrisonStay.Status.TRANSFERRED_OUT),
      stay?.let { PersonLocationPrison(it.prisonCode, it.arrivedAt) },
    )
  }
}
