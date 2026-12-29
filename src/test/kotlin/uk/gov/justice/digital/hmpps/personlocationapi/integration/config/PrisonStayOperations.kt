package uk.gov.justice.digital.hmpps.personlocationapi.integration.config

import org.springframework.data.repository.findByIdOrNull
import uk.gov.justice.digital.hmpps.personlocationapi.integration.DataGenerator.personIdentifier
import uk.gov.justice.digital.hmpps.personlocationapi.integration.DataGenerator.prisonCode
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.IdGenerator.newUuid
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.PrisonStay
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.PrisonStayRepository
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

typealias PrisonStayProvider = () -> PrisonStay

interface PrisonStayOperations {
  fun findStay(uuid: UUID): PrisonStay?
  fun givenStay(ps: PrisonStayProvider): PrisonStay
}

class PrisonStayOperationsImpl(
  private val stayRepository: PrisonStayRepository,
) : PrisonStayOperations {
  override fun findStay(uuid: UUID): PrisonStay? = stayRepository.findByIdOrNull(uuid)
  override fun givenStay(ps: PrisonStayProvider): PrisonStay = stayRepository.save(ps())

  companion object {
    fun prisonStay(
      personIdentifier: String = personIdentifier(),
      prisonCode: String = prisonCode(),
      status: PrisonStay.Status = PrisonStay.Status.RESIDENT,
      arrivedAt: LocalDateTime = LocalDateTime.now().minusDays(1),
      departedAt: LocalDateTime? = null,
      id: UUID = newUuid(),
    ): PrisonStayProvider = {
      PrisonStay(
        personIdentifier,
        prisonCode,
        status,
        arrivedAt.truncatedTo(ChronoUnit.SECONDS),
        departedAt?.truncatedTo(ChronoUnit.SECONDS),
        id,
      )
    }
  }
}
