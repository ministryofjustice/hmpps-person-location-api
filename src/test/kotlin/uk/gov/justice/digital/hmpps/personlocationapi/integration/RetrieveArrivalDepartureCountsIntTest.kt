package uk.gov.justice.digital.hmpps.personlocationapi.integration

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import uk.gov.justice.digital.hmpps.personlocationapi.access.Roles.PRISON_ARRIVALS_RO
import uk.gov.justice.digital.hmpps.personlocationapi.access.Roles.PRISON_DEPARTURES_RO
import uk.gov.justice.digital.hmpps.personlocationapi.integration.DataGenerator.personIdentifier
import uk.gov.justice.digital.hmpps.personlocationapi.integration.DataGenerator.prisonCode
import uk.gov.justice.digital.hmpps.personlocationapi.integration.config.CustodialEpisodeOperations
import uk.gov.justice.digital.hmpps.personlocationapi.integration.config.CustodialEpisodeOperationsImpl.Companion.custodialEpisode
import uk.gov.justice.digital.hmpps.personlocationapi.integration.config.ExternalJourneyOperations
import uk.gov.justice.digital.hmpps.personlocationapi.integration.config.ExternalJourneyOperationsImpl.Companion.externalJourney
import uk.gov.justice.digital.hmpps.personlocationapi.integration.config.PrisonStayOperations
import uk.gov.justice.digital.hmpps.personlocationapi.integration.config.PrisonStayOperationsImpl.Companion.prisonStay
import uk.gov.justice.digital.hmpps.personlocationapi.model.ArrivalDepartureCounts
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.ExternalJourney
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.PrisonStay
import java.time.LocalDateTime

class RetrieveArrivalDepartureCountsIntTest(
  @Autowired episodeOps: CustodialEpisodeOperations,
  @Autowired stayOps: PrisonStayOperations,
  @Autowired journeyOps: ExternalJourneyOperations,
) : IntegrationTest(),
  CustodialEpisodeOperations by episodeOps,
  PrisonStayOperations by stayOps,
  ExternalJourneyOperations by journeyOps {

  @Test
  fun `401 unauthorised without a valid token`() {
    webTestClient
      .get()
      .uri(RETRIEVE_ARRIVAL_DEPARTURE_COUNTS, prisonCode())
      .exchange()
      .expectStatus()
      .isUnauthorized
  }

  @Test
  fun `403 forbidden without correct role`() {
    retrieveCountsFor(personIdentifier(), role = "ROLE_ANY__OTHER__RW").expectStatus().isForbidden
  }

  @Test
  fun `200 ok when no arrivals or departures`() {
    (val arrived, val departed, val enRoute) = retrieveCountsFor(prisonCode()).successResponse<ArrivalDepartureCounts>()
    assertThat(arrived).isEqualTo(0)
    assertThat(departed).isEqualTo(0)
    assertThat(enRoute).isEqualTo(0)
  }

  @Test
  fun `200 ok returns counts correctly`() {
    val now = LocalDateTime.now()
    val prisonCode = prisonCode()

    val naPi = personIdentifier()
    val newArrival = givenStay(prisonStay(naPi, prisonCode, arrivedAt = now.minusHours(1)))
    givenEpisode(custodialEpisode(personIdentifier = naPi, commencedAt = newArrival.arrivedAt))

    val trPi = personIdentifier()
    givenStay(
      prisonStay(
        trPi,
        prisonCode(),
        PrisonStay.Status.TRANSFERRED_OUT,
        now.minusDays(7),
        now.minusHours(1),
      ),
    )
    val transfer = givenStay(prisonStay(trPi, prisonCode, arrivedAt = now.minusMinutes(20)))
    givenEpisode(custodialEpisode(personIdentifier = trPi, commencedAt = transfer.arrivedAt))

    val rPi = personIdentifier()
    givenStay(
      prisonStay(
        rPi,
        prisonCode,
        PrisonStay.Status.TRANSFERRED_OUT,
        now.minusDays(7),
        now.minusMinutes(50),
      ),
    )
    val ret = givenStay(prisonStay(rPi, prisonCode, arrivedAt = now.minusMinutes(40)))
    givenEpisode(custodialEpisode(personIdentifier = rPi, commencedAt = ret.arrivedAt))

    givenStay(
      prisonStay(
        personIdentifier(),
        prisonCode,
        PrisonStay.Status.TRANSFERRED_OUT,
        now.minusDays(7),
        now.minusMinutes(10),
      ),
    )

    givenStay(
      prisonStay(
        personIdentifier(),
        prisonCode,
        PrisonStay.Status.RELEASED,
        now.minusDays(7),
        now.minusHours(1),
      ),
    )

    givenJourney(
      externalJourney(
        type = ExternalJourney.Type.TRANSFER,
        status = ExternalJourney.Status.IN_TRANSIT,
        destination = prisonCode,
        concludedAt = null,
      ),
    )

    (val arrived, val departed, val enRoute) = retrieveCountsFor(prisonCode).successResponse<ArrivalDepartureCounts>()
    assertThat(arrived).isEqualTo(3)
    assertThat(departed).isEqualTo(3)
    assertThat(enRoute).isEqualTo(1)
  }

  private fun retrieveCountsFor(
    prisonCode: String,
    role: String? = listOf(PRISON_ARRIVALS_RO, PRISON_DEPARTURES_RO).random(),
  ) = webTestClient
    .get()
    .uri(RETRIEVE_ARRIVAL_DEPARTURE_COUNTS, prisonCode)
    .headers(setAuthorisation(username = DEFAULT_USERNAME, roles = listOfNotNull(role)))
    .exchange()

  companion object {
    const val RETRIEVE_ARRIVAL_DEPARTURE_COUNTS = "/integrations/prisons/{prisonCode}/arrival-departure-counts"
  }
}
