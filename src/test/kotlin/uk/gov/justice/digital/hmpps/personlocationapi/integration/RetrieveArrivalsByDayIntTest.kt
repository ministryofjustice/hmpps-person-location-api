package uk.gov.justice.digital.hmpps.personlocationapi.integration

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import uk.gov.justice.digital.hmpps.personlocationapi.access.Roles
import uk.gov.justice.digital.hmpps.personlocationapi.integration.DataGenerator.personIdentifier
import uk.gov.justice.digital.hmpps.personlocationapi.integration.DataGenerator.prisonCode
import uk.gov.justice.digital.hmpps.personlocationapi.integration.config.CustodialEpisodeOperations
import uk.gov.justice.digital.hmpps.personlocationapi.integration.config.CustodialEpisodeOperationsImpl.Companion.custodialEpisode
import uk.gov.justice.digital.hmpps.personlocationapi.integration.config.PrisonStayOperations
import uk.gov.justice.digital.hmpps.personlocationapi.integration.config.PrisonStayOperationsImpl.Companion.prisonStay
import uk.gov.justice.digital.hmpps.personlocationapi.model.PrisonArrivals
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.PrisonStay
import java.time.LocalDate

class RetrieveArrivalsByDayIntTest(
  @Autowired episodeOps: CustodialEpisodeOperations,
  @Autowired stayOps: PrisonStayOperations,
) : IntegrationTest(),
  CustodialEpisodeOperations by episodeOps,
  PrisonStayOperations by stayOps {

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
    retrieveArrivalsFor(personIdentifier(), role = "ROLE_ANY__OTHER__RW").expectStatus().isForbidden
  }

  @Test
  fun `200 ok when no arrivals for day`() {
    val res = retrieveArrivalsFor(prisonCode(), null).successResponse<PrisonArrivals>()
    assertThat(res.arrivals).isEmpty()
  }

  @Test
  fun `200 ok - identify arrivals and distinguish between returns and transfers`() {
    val date = LocalDate.now().minusDays(1)
    val prisonCode = prisonCode()

    val naPi = personIdentifier()
    val newArrival = givenStay(prisonStay(naPi, prisonCode, arrivedAt = date.atTime(10, 0)))
    givenEpisode(custodialEpisode(personIdentifier = naPi, commencedAt = newArrival.arrivedAt))

    val trPi = personIdentifier()
    givenStay(
      prisonStay(
        trPi,
        prisonCode(),
        PrisonStay.Status.TRANSFERRED_OUT,
        date.minusDays(7).atTime(12, 0),
        date.atTime(9, 30),
      ),
    )
    val transfer = givenStay(prisonStay(trPi, prisonCode, arrivedAt = date.atTime(11, 0)))
    givenEpisode(custodialEpisode(personIdentifier = trPi, commencedAt = transfer.arrivedAt))

    val rPi = personIdentifier()
    givenStay(
      prisonStay(
        rPi,
        prisonCode,
        PrisonStay.Status.TRANSFERRED_OUT,
        date.minusDays(7).atTime(12, 0),
        date.atTime(9, 30),
      ),
    )
    val ret = givenStay(prisonStay(rPi, prisonCode, arrivedAt = date.atTime(10, 30)))
    givenEpisode(custodialEpisode(personIdentifier = rPi, commencedAt = ret.arrivedAt))

    val res = retrieveArrivalsFor(prisonCode, date).successResponse<PrisonArrivals>()
    assertThat(res.arrivals).hasSize(3)
    assertThat(res.arrivals.map { it.personIdentifier }).containsExactly(trPi, rPi, naPi)
  }

  private fun retrieveArrivalsFor(
    prisonCode: String,
    date: LocalDate? = LocalDate.now().minusDays(1),
    role: String? = Roles.PRISON_ARRIVALS_RO,
  ) = webTestClient
    .get()
    .uri { builder ->
      builder.path(RETRIEVE_ARRIVALS_FOR_DAY)
      date?.also { builder.queryParam("date", it) }
      builder.build(prisonCode)
    }
    .headers(setAuthorisation(username = DEFAULT_USERNAME, roles = listOfNotNull(role)))
    .exchange()

  companion object {
    const val RETRIEVE_ARRIVALS_FOR_DAY = "/integrations/prisons/{prisonCode}/arrivals"
  }
}
