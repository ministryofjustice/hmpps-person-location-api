package uk.gov.justice.digital.hmpps.personlocationapi.integration

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import uk.gov.justice.digital.hmpps.personlocationapi.access.Roles
import uk.gov.justice.digital.hmpps.personlocationapi.integration.DataGenerator.personIdentifier
import uk.gov.justice.digital.hmpps.personlocationapi.integration.DataGenerator.prisonCode
import uk.gov.justice.digital.hmpps.personlocationapi.integration.config.CustodialEpisodeOperations
import uk.gov.justice.digital.hmpps.personlocationapi.integration.config.ExternalJourneyOperations
import uk.gov.justice.digital.hmpps.personlocationapi.integration.config.ExternalJourneyOperationsImpl.Companion.externalJourney
import uk.gov.justice.digital.hmpps.personlocationapi.integration.config.PrisonStayOperations
import uk.gov.justice.digital.hmpps.personlocationapi.integration.config.PrisonStayOperationsImpl.Companion.prisonStay
import uk.gov.justice.digital.hmpps.personlocationapi.model.PrisonDepartures
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.ExternalJourney
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.PrisonStay
import java.time.LocalDate
import java.time.format.DateTimeFormatter.ISO_DATE

class RetrieveDeparturesByDayIntTest(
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
      .uri(RETRIEVE_ARRIVALS_FOR_DAY, prisonCode())
      .exchange()
      .expectStatus()
      .isUnauthorized
  }

  @Test
  fun `403 forbidden without correct role`() {
    retrieveDeparturesFor(personIdentifier(), role = "ROLE_ANY__OTHER__RW").expectStatus().isForbidden
  }

  @Test
  fun `200 ok when no departures for day`() {
    val res = retrieveDeparturesFor(prisonCode(), null).successResponse<PrisonDepartures>()
    assertThat(res.departures).isEmpty()
  }

  @Test
  fun `200 ok - identify departures and distinguish between releases and transfers`() {
    val date = LocalDate.now().minusDays(1)
    val prisonCode = prisonCode()

    val transfer = givenStay(
      prisonStay(
        personIdentifier(),
        prisonCode,
        PrisonStay.Status.TRANSFERRED_OUT,
        date.minusDays(7).atTime(12, 0),
        date.atTime(9, 30),
      ),
    )

    val release = givenStay(
      prisonStay(
        personIdentifier(),
        prisonCode,
        PrisonStay.Status.RELEASED,
        date.minusDays(7).atTime(12, 0),
        date.atTime(11, 30),
      ),
    )

    val res = retrieveDeparturesFor(prisonCode, date).successResponse<PrisonDepartures>()
    assertThat(res.departures).hasSize(2)
    assertThat(res.departures.map { it.personIdentifier }).containsExactly(release.personIdentifier, transfer.personIdentifier)
  }

  @Test
  fun `200 ok - can distinguish between court and tap departures`() {
    val date = LocalDate.now().minusDays(1)
    val prisonCode = prisonCode()

    val tap = givenJourney(
      externalJourney(
        origin = prisonCode,
        destination = null,
        commencedAt = date.atTime(8, 0),
        concludedAt = null,
      ),
    )
    val court = givenJourney(
      externalJourney(
        type = ExternalJourney.Type.COURT_APPEARANCE,
        origin = prisonCode,
        destination = prisonCode,
        commencedAt = date.atTime(10, 0),
        concludedAt = date.atTime(14, 0),
      ),
    )

    val res = retrieveDeparturesFor(prisonCode, date).successResponse<PrisonDepartures>()
    assertThat(res.departures).hasSize(2)
    assertThat(res.departures.map { it.personIdentifier })
      .containsExactly(court.personIdentifier, tap.personIdentifier)
  }

  private fun retrieveDeparturesFor(
    prisonCode: String,
    date: LocalDate? = LocalDate.now().minusDays(1),
    role: String? = Roles.PRISON_DEPARTURES_RO,
  ) = webTestClient
    .get()
    .uri { builder ->
      builder.path(RETRIEVE_ARRIVALS_FOR_DAY)
      date?.also { builder.queryParam("date", ISO_DATE.format(it)) }
      builder.build(prisonCode)
    }
    .headers(setAuthorisation(username = DEFAULT_USERNAME, roles = listOfNotNull(role)))
    .exchange()

  companion object {
    const val RETRIEVE_ARRIVALS_FOR_DAY = "/integrations/prisons/{prisonCode}/departures"
  }
}
