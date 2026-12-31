package uk.gov.justice.digital.hmpps.personlocationapi.integration

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import uk.gov.justice.digital.hmpps.personlocationapi.access.Roles
import uk.gov.justice.digital.hmpps.personlocationapi.integration.DataGenerator.personIdentifier
import uk.gov.justice.digital.hmpps.personlocationapi.integration.config.CustodialEpisodeOperations
import uk.gov.justice.digital.hmpps.personlocationapi.integration.config.CustodialEpisodeOperationsImpl.Companion.custodialEpisode
import uk.gov.justice.digital.hmpps.personlocationapi.integration.config.PrisonStayOperations
import uk.gov.justice.digital.hmpps.personlocationapi.integration.config.PrisonStayOperationsImpl.Companion.prisonStay
import uk.gov.justice.digital.hmpps.personlocationapi.model.PersonLocationPrison
import uk.gov.justice.digital.hmpps.personlocationapi.model.PersonLocationStatus
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.CustodialEpisode
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.PrisonStay
import java.time.LocalDateTime

class RetrieveLocationStatusIntTest(
  @Autowired episodeOps: CustodialEpisodeOperations,
  @Autowired stayOps: PrisonStayOperations,
) : IntegrationTest(),
  CustodialEpisodeOperations by episodeOps,
  PrisonStayOperations by stayOps {

  @Test
  fun `401 unauthorised without a valid token`() {
    webTestClient
      .get()
      .uri(RETRIEVE_LOCATION_STATUS, personIdentifier())
      .exchange()
      .expectStatus()
      .isUnauthorized
  }

  @Test
  fun `403 forbidden without correct role`() {
    retrieveLocationStatus(personIdentifier(), "ROLE_ANY__OTHER__RW").expectStatus().isForbidden
  }

  @Test
  fun `200 ok when not found`() {
    val personIdentifier = personIdentifier()
    val res = retrieveLocationStatus(personIdentifier).successResponse<PersonLocationStatus>()
    with(res) {
      assertThat(inCustody).isFalse
      assertThat(temporarilyAbsent).isFalse
      assertThat(isUnlawfullyAtLarge).isFalse
      assertThat(responsiblePrison).isNull()
    }
  }

  @Test
  fun `200 ok when not in custody`() {
    val episode = givenEpisode(custodialEpisode(concludedAt = LocalDateTime.now(), status = CustodialEpisode.Status.COMPLETED))
    assertThat(episode.status).isEqualTo(CustodialEpisode.Status.COMPLETED)
    val stay = givenStay(prisonStay(personIdentifier = episode.personIdentifier, departedAt = episode.concludedAt, status = PrisonStay.Status.RELEASED))
    assertThat(stay.status).isEqualTo(PrisonStay.Status.RELEASED)

    val res = retrieveLocationStatus(episode.personIdentifier).successResponse<PersonLocationStatus>()
    with(res) {
      assertThat(inCustody).isFalse
      assertThat(temporarilyAbsent).isFalse
      assertThat(isUnlawfullyAtLarge).isFalse
      assertThat(responsiblePrison).isNull()
    }
  }

  @Test
  fun `200 ok can retrieve a person in custody and currently resident`() {
    val episode = givenEpisode(custodialEpisode())
    assertThat(episode.status).isEqualTo(CustodialEpisode.Status.ACTIVE)
    val stay = givenStay(prisonStay(personIdentifier = episode.personIdentifier))
    assertThat(stay.status).isEqualTo(PrisonStay.Status.RESIDENT)

    val res = retrieveLocationStatus(episode.personIdentifier).successResponse<PersonLocationStatus>()
    with(res) {
      assertThat(inCustody).isTrue
      assertThat(isUnlawfullyAtLarge).isFalse
      assertThat(temporarilyAbsent).isFalse
      assertThat(responsiblePrison).isEqualTo(PersonLocationPrison(stay.prisonCode, stay.arrivedAt))
    }
  }

  @Test
  fun `200 ok can retrieve a person temporarily absent`() {
    val episode = givenEpisode(custodialEpisode(status = CustodialEpisode.Status.TEMPORARY_ABSENCE))
    assertThat(episode.status).isEqualTo(CustodialEpisode.Status.TEMPORARY_ABSENCE)
    val stay = givenStay(prisonStay(personIdentifier = episode.personIdentifier, status = PrisonStay.Status.IN_TRANSIT_EXTERNAL))
    assertThat(stay.status).isEqualTo(PrisonStay.Status.IN_TRANSIT_EXTERNAL)

    val res = retrieveLocationStatus(episode.personIdentifier).successResponse<PersonLocationStatus>()
    with(res) {
      assertThat(inCustody).isTrue
      assertThat(temporarilyAbsent).isTrue
      assertThat(isUnlawfullyAtLarge).isFalse
      assertThat(responsiblePrison).isEqualTo(PersonLocationPrison(stay.prisonCode, stay.arrivedAt))
    }
  }

  @Test
  fun `200 ok can retrieve a person unlawfully at large`() {
    val episode = givenEpisode(custodialEpisode(status = CustodialEpisode.Status.UNLAWFULLY_AT_LARGE))
    assertThat(episode.status).isEqualTo(CustodialEpisode.Status.UNLAWFULLY_AT_LARGE)
    val stay = givenStay(prisonStay(personIdentifier = episode.personIdentifier, status = PrisonStay.Status.RELEASED))
    assertThat(stay.status).isEqualTo(PrisonStay.Status.RELEASED)

    val res = retrieveLocationStatus(episode.personIdentifier).successResponse<PersonLocationStatus>()
    with(res) {
      assertThat(isUnlawfullyAtLarge).isTrue
      assertThat(inCustody).isFalse
      assertThat(temporarilyAbsent).isFalse
      assertThat(responsiblePrison).isEqualTo(PersonLocationPrison(stay.prisonCode, stay.arrivedAt))
    }
  }

  private fun retrieveLocationStatus(
    personIdentifier: String,
    role: String? = Roles.PERSON_LOCATION_STATUS_RO,
  ) = webTestClient
    .get()
    .uri(RETRIEVE_LOCATION_STATUS, personIdentifier)
    .headers(setAuthorisation(username = DEFAULT_USERNAME, roles = listOfNotNull(role)))
    .exchange()

  companion object {
    const val RETRIEVE_LOCATION_STATUS = "/integrations/people/{personIdentifier}/location-status"
  }
}
