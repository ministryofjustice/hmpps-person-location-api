package uk.gov.justice.digital.hmpps.personlocationapi.integration.config

import org.springframework.data.repository.findByIdOrNull
import uk.gov.justice.digital.hmpps.personlocationapi.integration.DataGenerator.personIdentifier
import uk.gov.justice.digital.hmpps.personlocationapi.integration.DataGenerator.prisonCode
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.IdGenerator.newUuid
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.ExternalJourney
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.ExternalJourney.Status
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.ExternalJourneyRepository
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.values.externalreference.ExternalReference
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

typealias ExternalJourneyProvider = () -> ExternalJourney

interface ExternalJourneyOperations {
  fun findJourney(uuid: UUID): ExternalJourney?
  fun givenJourney(ejp: ExternalJourneyProvider): ExternalJourney
}

class ExternalJourneyOperationsImpl(
  private val journeyRepository: ExternalJourneyRepository,
) : ExternalJourneyOperations {
  override fun findJourney(uuid: UUID): ExternalJourney? = journeyRepository.findByIdOrNull(uuid)
  override fun givenJourney(ejp: ExternalJourneyProvider): ExternalJourney = journeyRepository.save(ejp())

  companion object {
    fun externalJourney(
      personIdentifier: String = personIdentifier(),
      type: ExternalJourney.Type = ExternalJourney.Type.TEMPORARY_ABSENCE,
      status: Status = Status.COMPLETED,
      commencedAt: LocalDateTime = LocalDateTime.now().minusDays(1),
      concludedAt: LocalDateTime? = commencedAt.plusHours(2),
      origin: String = prisonCode(),
      destination: String? = origin,
      externalReference: ExternalReference? = null,
      id: UUID = newUuid(),
    ): ExternalJourneyProvider = {
      ExternalJourney(
        personIdentifier,
        type,
        status,
        commencedAt.truncatedTo(ChronoUnit.SECONDS),
        concludedAt?.truncatedTo(ChronoUnit.SECONDS),
        origin,
        destination,
        externalReference,
        id,
      )
    }
  }
}
