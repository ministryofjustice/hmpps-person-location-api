package uk.gov.justice.digital.hmpps.personlocationapi.integration.refreshintervals

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import uk.gov.justice.digital.hmpps.personlocationapi.event.internal.RefreshPersonMovementIntervals
import uk.gov.justice.digital.hmpps.personlocationapi.integration.DataGenerator.externalReference
import uk.gov.justice.digital.hmpps.personlocationapi.integration.DataGenerator.newId
import uk.gov.justice.digital.hmpps.personlocationapi.integration.DataGenerator.personIdentifier
import uk.gov.justice.digital.hmpps.personlocationapi.integration.IntegrationTest
import uk.gov.justice.digital.hmpps.personlocationapi.integration.config.CustodialSeriesOperations
import uk.gov.justice.digital.hmpps.personlocationapi.integration.config.CustodialSeriesOperationsImpl.Companion.custodialSeries
import uk.gov.justice.digital.hmpps.personlocationapi.integration.config.ExternalMovementOperations
import uk.gov.justice.digital.hmpps.personlocationapi.integration.config.ExternalMovementOperationsImpl.Companion.court
import uk.gov.justice.digital.hmpps.personlocationapi.integration.config.ExternalMovementOperationsImpl.Companion.externalMovement
import uk.gov.justice.digital.hmpps.personlocationapi.integration.config.ExternalMovementOperationsImpl.Companion.prison
import uk.gov.justice.digital.hmpps.personlocationapi.model.action.movement.ApplyOccurredAt
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.CustodialEpisode
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.CustodialEpisodeRepository
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.CustodialSeries
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.ExternalJourney
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.ExternalJourneyRepository
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.ExternalMovement
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.PrisonStay
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.PrisonStayRepository
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.values.CodedReason
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.values.SimpleLocation
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.values.externalreference.ExternalReferenceEntity
import java.time.LocalDate
import java.time.LocalDateTime

class RefreshIntervalsIntTest(
  @Autowired seriesOps: CustodialSeriesOperations,
  @Autowired moveOps: ExternalMovementOperations,
  @Autowired private val stayRepository: PrisonStayRepository,
  @Autowired private val episodeRepository: CustodialEpisodeRepository,
  @Autowired private val journeyRepository: ExternalJourneyRepository,
) : IntegrationTest(),
  CustodialSeriesOperations by seriesOps,
  ExternalMovementOperations by moveOps {

  @Test
  fun `can correctly add new stays and episodes for single series`() {
    val personIdentifier = personIdentifier()
    val start = LocalDate.now().atTime(10, 0).minusDays(14)
    val series = givenSeries(custodialSeries(personIdentifier, openedAt = start))
    val prisonOne = prison()
    val prisonTwo = prison()
    val admission = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prisonOne,
        occurredAt = start,
      ),
    )
    val tapDep = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.TEMPORARY_ABSENCE,
        origin = prisonOne,
        scheduleReference = externalReference(ExternalReferenceEntity.TEMPORARY_ABSENCE),
        occurredAt = admission.occurredAt.plusDays(1),
      ),
    )
    val tapArr = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.TEMPORARY_ABSENCE,
        destination = prisonOne,
        occurredAt = tapDep.occurredAt.plusHours(4),
      ),
    )
    val trDep = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.TRANSFER,
        origin = prisonOne,
        destination = prisonTwo,
        occurredAt = tapArr.occurredAt.plusDays(2),
      ),
    )
    val trArr = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        origin = prisonOne,
        destination = prisonTwo,
        occurredAt = trDep.occurredAt.plusHours(2),
      ),
    )
    val courtApp = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.COURT_APPEARANCE,
        origin = prisonTwo,
        scheduleReference = externalReference(ExternalReferenceEntity.COURT_APPEARANCE),
        occurredAt = trArr.occurredAt.plusDays(1),
      ),
    )
    val rel = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        origin = prisonTwo,
        occurredAt = courtApp.occurredAt.plusHours(4),
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(2)
    with(stays.first()) {
      assertThat(arrivedAt).isEqualTo(admission.occurredAt)
      assertThat(departedAt).isEqualTo(trDep.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.TRANSFERRED_OUT)
    }
    with(stays.last()) {
      assertThat(arrivedAt).isEqualTo(trArr.occurredAt)
      assertThat(departedAt).isEqualTo(rel.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }

    val episode = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).single()
    assertThat(episode.commencedAt).isEqualTo(stays.first().arrivedAt)
    assertThat(episode.concludedAt).isEqualTo(stays.last().departedAt)
    assertThat(episode.status).isEqualTo(CustodialEpisode.Status.COMPLETED)

    val journeys = journeyRepository.findAllByPersonIdentifierOrderByCommencedAtAsc(personIdentifier)
    assertThat(journeys).hasSize(3)
    with(journeys.first()) {
      assertThat(type).isEqualTo(ExternalJourney.Type.TEMPORARY_ABSENCE)
      assertThat(externalReference).isEqualTo(tapDep.scheduleReference!!)
      assertThat(origin).isEqualTo(prisonOne.code)
      assertThat(destination).isEqualTo(prisonOne.code)
    }
    with(journeys[1]) {
      assertThat(type).isEqualTo(ExternalJourney.Type.TRANSFER)
      assertThat(origin).isEqualTo(prisonOne.code)
      assertThat(destination).isEqualTo(prisonTwo.code)
    }
    with(journeys.last()) {
      assertThat(type).isEqualTo(ExternalJourney.Type.COURT_APPEARANCE)
      assertThat(externalReference).isEqualTo(courtApp.scheduleReference!!)
      assertThat(origin).isEqualTo(prisonTwo.code)
    }
  }

  @Test
  fun `can correctly add new stays and episodes for multiple series`() {
    val personIdentifier = personIdentifier()
    val start = LocalDate.now().atTime(10, 0).minusDays(14)
    val prisonOne = prison()
    val prisonTwo = prison()
    val seriesOne = givenSeries(
      custodialSeries(
        personIdentifier,
        openedAt = start,
        closedAt = start.plusDays(5),
        status = CustodialSeries.Status.CLOSED,
        isActive = false,
      ),
    )
    val admissionOne = givenMovement(
      externalMovement(
        seriesOne,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prisonOne,
        occurredAt = start,
      ),
    )
    val relOne = givenMovement(
      externalMovement(
        seriesOne,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        origin = prisonOne,
        occurredAt = admissionOne.occurredAt.plusDays(2),
      ),
    )
    val seriesTwo = givenSeries(
      custodialSeries(
        personIdentifier,
        openedAt = start.plusDays(7),
      ),
    )
    val admissionTwo = givenMovement(
      externalMovement(
        seriesTwo,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prisonTwo,
        occurredAt = seriesTwo.openedAt,
      ),
    )
    val tapDep = givenMovement(
      externalMovement(
        seriesTwo,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.TEMPORARY_ABSENCE,
        origin = prisonTwo,
        scheduleReference = externalReference(ExternalReferenceEntity.TEMPORARY_ABSENCE),
        occurredAt = admissionTwo.occurredAt.plusDays(1),
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(2)
    with(stays.first()) {
      assertThat(arrivedAt).isEqualTo(admissionOne.occurredAt)
      assertThat(departedAt).isEqualTo(relOne.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }
    with(stays.last()) {
      assertThat(arrivedAt).isEqualTo(admissionTwo.occurredAt)
      assertThat(departedAt).isNull()
      assertThat(status).isEqualTo(PrisonStay.Status.IN_TRANSIT_EXTERNAL)
    }
    val episodes = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).reversed()
    assertThat(episodes).hasSize(2)

    val episodeOne = episodes.first()
    assertThat(episodeOne.commencedAt).isEqualTo(stays.first().arrivedAt)
    assertThat(episodeOne.concludedAt).isEqualTo(stays.first().departedAt)
    assertThat(episodeOne.status).isEqualTo(CustodialEpisode.Status.COMPLETED)

    val episodeTwo = episodes.last()
    assertThat(episodeTwo.commencedAt).isEqualTo(stays.last().arrivedAt)
    assertThat(episodeTwo.concludedAt).isNull()
    assertThat(episodeTwo.status).isEqualTo(CustodialEpisode.Status.TEMPORARY_ABSENCE)

    val journeys = journeyRepository.findAllByPersonIdentifierOrderByCommencedAtAsc(personIdentifier)
    assertThat(journeys).hasSize(1)
    with(journeys.single()) {
      assertThat(type).isEqualTo(ExternalJourney.Type.TEMPORARY_ABSENCE)
      assertThat(externalReference).isEqualTo(tapDep.scheduleReference!!)
      assertThat(status).isEqualTo(ExternalJourney.Status.IN_TRANSIT)
      assertThat(origin).isEqualTo(prisonTwo.code)
      assertThat(destination).isNull()
    }
  }

  @Test
  fun `editing tap movement does not change stay dates`() {
    val personIdentifier = personIdentifier()
    val start = LocalDate.now().atTime(10, 0).minusDays(14)
    val series = givenSeries(custodialSeries(personIdentifier, openedAt = start))
    val prisonOne = prison()
    val admission = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prisonOne,
        occurredAt = start,
      ),
    )
    val tapDep = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.TEMPORARY_ABSENCE,
        origin = prisonOne,
        scheduleReference = externalReference(ExternalReferenceEntity.TEMPORARY_ABSENCE),
        occurredAt = admission.occurredAt.plusDays(1),
      ),
    )
    val tapArr = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.TEMPORARY_ABSENCE,
        destination = prisonOne,
        occurredAt = tapDep.occurredAt.plusHours(4),
      ),
    )
    val rel = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        origin = prisonOne,
        occurredAt = tapArr.occurredAt.plusDays(5),
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val validateStays: () -> Unit = {
      val stay = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier).single()
      assertThat(stay.arrivedAt).isEqualTo(admission.occurredAt)
      assertThat(stay.departedAt).isEqualTo(rel.occurredAt)
      assertThat(stay.status).isEqualTo(PrisonStay.Status.RELEASED)
      val episode = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).single()
      assertThat(episode.commencedAt).isEqualTo(stay.arrivedAt)
      assertThat(episode.concludedAt).isEqualTo(stay.departedAt)
      assertThat(episode.status).isEqualTo(CustodialEpisode.Status.COMPLETED)
    }

    validateStays()

    transactionTemplate.executeWithoutResult {
      val dep = requireNotNull(findMovement(tapDep.id))
        .applyOccurredAt(ApplyOccurredAt(tapDep.occurredAt.plusDays(1)))
      requireNotNull(findMovement(tapArr.id))
        .applyOccurredAt(ApplyOccurredAt(dep.occurredAt.plusHours(6)))
    }

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier, tapDep.occurredAt))

    validateStays()

    val journeys = journeyRepository.findAllByPersonIdentifierOrderByCommencedAtAsc(personIdentifier)
    assertThat(journeys).hasSize(1)
    with(journeys.single()) {
      assertThat(type).isEqualTo(ExternalJourney.Type.TEMPORARY_ABSENCE)
      assertThat(externalReference).isEqualTo(tapDep.scheduleReference!!)
      assertThat(origin).isEqualTo(prisonOne.code)
      assertThat(destination).isEqualTo(prisonOne.code)
    }
  }

  @Test
  fun `can correctly update stay and episode when movements updated`() {
    val personIdentifier = personIdentifier()
    val start = LocalDate.now().atTime(10, 0).minusDays(14)
    val prisonOne = prison()
    val prisonTwo = prison()
    val seriesOne = givenSeries(
      custodialSeries(
        personIdentifier,
        openedAt = start,
        closedAt = start.plusDays(5),
        status = CustodialSeries.Status.CLOSED,
        isActive = false,
      ),
    )
    val admissionOne = givenMovement(
      externalMovement(
        seriesOne,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prisonOne,
        occurredAt = start,
      ),
    )
    val relOne = givenMovement(
      externalMovement(
        seriesOne,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        origin = prisonOne,
        occurredAt = admissionOne.occurredAt.plusDays(2),
      ),
    )
    val seriesTwo = givenSeries(
      custodialSeries(
        personIdentifier,
        openedAt = start.plusDays(7),
      ),
    )
    val admissionTwo = givenMovement(
      externalMovement(
        seriesTwo,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prisonTwo,
        occurredAt = seriesTwo.openedAt,
      ),
    )
    val relTwo = givenMovement(
      externalMovement(
        seriesTwo,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        origin = prisonTwo,
        occurredAt = admissionTwo.occurredAt.plusDays(5),
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(2)
    with(stays.first()) {
      assertThat(arrivedAt).isEqualTo(admissionOne.occurredAt)
      assertThat(departedAt).isEqualTo(relOne.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }
    with(stays.last()) {
      assertThat(arrivedAt).isEqualTo(admissionTwo.occurredAt)
      assertThat(departedAt).isEqualTo(relTwo.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }

    val episodes = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).reversed()
    assertThat(episodes).hasSize(2)

    val episodeOne = episodes.first()
    assertThat(episodeOne.commencedAt).isEqualTo(stays.first().arrivedAt)
    assertThat(episodeOne.concludedAt).isEqualTo(stays.first().departedAt)
    assertThat(episodeOne.status).isEqualTo(CustodialEpisode.Status.COMPLETED)

    val episodeTwo = episodes.last()
    assertThat(episodeTwo.commencedAt).isEqualTo(stays.last().arrivedAt)
    assertThat(episodeTwo.concludedAt).isEqualTo(stays.last().departedAt)
    assertThat(episodeTwo.status).isEqualTo(CustodialEpisode.Status.COMPLETED)

    transactionTemplate.executeWithoutResult {
      requireNotNull(findMovement(admissionTwo.id))
        .applyOccurredAt(ApplyOccurredAt(admissionTwo.occurredAt.plusDays(1)))
      requireNotNull(findMovement(relTwo.id))
        .applyOccurredAt(ApplyOccurredAt(relTwo.occurredAt.minusDays(1)))
    }

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier, admissionTwo.occurredAt))

    val updatedStays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)

    assertThat(updatedStays).hasSize(2)
    with(updatedStays.first()) {
      assertThat(arrivedAt).isEqualTo(admissionOne.occurredAt)
      assertThat(departedAt).isEqualTo(relOne.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }
    with(updatedStays.last()) {
      assertThat(arrivedAt).isEqualTo(admissionTwo.occurredAt.plusDays(1))
      assertThat(departedAt).isEqualTo(relTwo.occurredAt.minusDays(1))
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }
    val ep = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).reversed()
    assertThat(episodes).hasSize(2)

    val ep1 = ep.first()
    assertThat(ep1.commencedAt).isEqualTo(updatedStays.first().arrivedAt)
    assertThat(ep1.concludedAt).isEqualTo(updatedStays.first().departedAt)
    assertThat(ep1.status).isEqualTo(CustodialEpisode.Status.COMPLETED)

    val ep2 = ep.last()
    assertThat(ep2.commencedAt).isEqualTo(updatedStays.last().arrivedAt)
    assertThat(ep2.concludedAt).isEqualTo(updatedStays.last().departedAt)
    assertThat(ep2.status).isEqualTo(CustodialEpisode.Status.COMPLETED)

    val journeys = journeyRepository.findAllByPersonIdentifierOrderByCommencedAtAsc(personIdentifier)
    assertThat(journeys).isEmpty()
  }

  @Test
  fun `handles transfer in-transit where arrival has not yet occurred`() {
    val personIdentifier = personIdentifier()
    val start = LocalDate.now().atTime(10, 0).minusDays(5)
    val series = givenSeries(custodialSeries(personIdentifier, openedAt = start))
    val prisonOne = prison()
    val prisonTwo = prison()

    val admission = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prisonOne,
        occurredAt = start,
      ),
    )
    val trDep = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.TRANSFER,
        origin = prisonOne,
        destination = prisonTwo,
        occurredAt = admission.occurredAt.plusDays(2),
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(1)
    with(stays.single()) {
      assertThat(arrivedAt).isEqualTo(admission.occurredAt)
      assertThat(departedAt).isEqualTo(trDep.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.TRANSFERRED_OUT)
    }

    val episode = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).single()
    assertThat(episode.commencedAt).isEqualTo(admission.occurredAt)
    assertThat(episode.concludedAt).isNull()
    assertThat(episode.status).isEqualTo(CustodialEpisode.Status.TEMPORARY_ABSENCE)

    val journeys = journeyRepository.findAllByPersonIdentifierOrderByCommencedAtAsc(personIdentifier)
    assertThat(journeys).hasSize(1)
    with(journeys.single()) {
      assertThat(type).isEqualTo(ExternalJourney.Type.TRANSFER)
      assertThat(status).isEqualTo(ExternalJourney.Status.IN_TRANSIT)
      assertThat(origin).isEqualTo(prisonOne.code)
      assertThat(destination).isEqualTo(prisonTwo.code)
    }
  }

  @Test
  fun `recalculates stay and journey intervals when an intermediate movement is inserted retrospectively`() {
    val personIdentifier = personIdentifier()
    val start = LocalDate.now().atTime(10, 0).minusDays(10)
    val series = givenSeries(custodialSeries(personIdentifier, openedAt = start))
    val prisonOne = prison()

    val admission = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prisonOne,
        occurredAt = start,
      ),
    )
    val rel = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        origin = prisonOne,
        occurredAt = admission.occurredAt.plusDays(6),
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val tapDep = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.TEMPORARY_ABSENCE,
        origin = prisonOne,
        scheduleReference = externalReference(ExternalReferenceEntity.TEMPORARY_ABSENCE),
        occurredAt = admission.occurredAt.plusDays(2),
      ),
    )
    givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.TEMPORARY_ABSENCE,
        destination = prisonOne,
        occurredAt = tapDep.occurredAt.plusHours(6),
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier, tapDep.occurredAt))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(1)
    with(stays.single()) {
      assertThat(arrivedAt).isEqualTo(admission.occurredAt)
      assertThat(departedAt).isEqualTo(rel.occurredAt)
    }

    val journeys = journeyRepository.findAllByPersonIdentifierOrderByCommencedAtAsc(personIdentifier)
    assertThat(journeys).hasSize(1)
    assertThat(journeys.map { it.type }).containsExactly(ExternalJourney.Type.TEMPORARY_ABSENCE)
  }

  @Test
  fun `cleans up stays when intermediate movements are deleted`() {
    val personIdentifier = personIdentifier()
    val start = LocalDate.now().atTime(10, 0).minusDays(10)
    val series = givenSeries(custodialSeries(personIdentifier, openedAt = start))
    val prisonOne = prison()
    val prisonTwo = prison()

    val admission = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prisonOne,
        occurredAt = start,
      ),
    )
    val trDep = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.TRANSFER,
        origin = prisonOne,
        destination = prisonTwo,
        occurredAt = admission.occurredAt.plusDays(2),
      ),
    )
    val trArr = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        origin = prisonOne,
        destination = prisonTwo,
        occurredAt = trDep.occurredAt.plusHours(2),
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))
    assertThat(stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)).hasSize(2)

    removeMovement(trArr.id)
    removeMovement(trDep.id)

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier, admission.occurredAt))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)

    assertThat(stays).hasSize(1)
    with(stays.single()) {
      assertThat(prisonCode).isEqualTo(prisonOne.code)
      assertThat(departedAt).isNull()
      assertThat(status).isEqualTo(PrisonStay.Status.RESIDENT)
    }
  }

  @Test
  fun `handles court appearance round trip returning to the same prison without closing the stay`() {
    val personIdentifier = personIdentifier()
    val start = LocalDate.now().atTime(10, 0).minusDays(5)
    val series = givenSeries(custodialSeries(personIdentifier, openedAt = start))
    val prisonOne = prison()

    val admission = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prisonOne,
        occurredAt = start,
      ),
    )
    val courtDep = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.COURT_APPEARANCE,
        origin = prisonOne,
        scheduleReference = externalReference(ExternalReferenceEntity.COURT_APPEARANCE),
        occurredAt = admission.occurredAt.plusDays(1),
      ),
    )
    givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.COURT_APPEARANCE,
        destination = prisonOne,
        occurredAt = courtDep.occurredAt.plusHours(8),
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(1)
    with(stays.single()) {
      assertThat(status).isEqualTo(PrisonStay.Status.RESIDENT)
      assertThat(departedAt).isNull()
    }

    val journeys = journeyRepository.findAllByPersonIdentifierOrderByCommencedAtAsc(personIdentifier)
    assertThat(journeys).hasSize(1)
    with(journeys.single()) {
      assertThat(type).isEqualTo(ExternalJourney.Type.COURT_APPEARANCE)
      assertThat(status).isEqualTo(ExternalJourney.Status.COMPLETED)
      assertThat(origin).isEqualTo(prisonOne.code)
      assertThat(destination).isEqualTo(prisonOne.code)
    }
  }

  @Test
  fun `creates active stay and active episode for initial admission with no subsequent movements`() {
    val personIdentifier = personIdentifier()
    val start = LocalDate.now().atTime(9, 30).minusDays(1)
    val series = givenSeries(custodialSeries(personIdentifier, openedAt = start))
    val prisonOne = prison()

    val admission = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prisonOne,
        occurredAt = start,
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(1)
    with(stays.single()) {
      assertThat(arrivedAt).isEqualTo(admission.occurredAt)
      assertThat(departedAt).isNull()
      assertThat(status).isEqualTo(PrisonStay.Status.RESIDENT)
    }
    val episode = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).single()
    assertThat(episode.commencedAt).isEqualTo(admission.occurredAt)
    assertThat(episode.concludedAt).isNull()
    assertThat(episode.status).isEqualTo(CustodialEpisode.Status.ACTIVE)
  }

  @Test
  fun `UAL ends stay but not episode - status updated`() {
    val personIdentifier = personIdentifier()
    val start = LocalDate.now().atTime(9, 30).minusDays(1)
    val series = givenSeries(custodialSeries(personIdentifier, openedAt = start))
    val prisonOne = prison()
    val admission = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prisonOne,
        occurredAt = start,
      ),
    )
    val ual = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("UAL", "Unlawfully at large"),
        origin = prisonOne,
        destination = null,
        occurredAt = start.plusHours(4),
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(1)
    with(stays.single()) {
      assertThat(arrivedAt).isEqualTo(admission.occurredAt)
      assertThat(departedAt).isEqualTo(ual.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }
    val episode = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).single()
    assertThat(episode.commencedAt).isEqualTo(admission.occurredAt)
    assertThat(episode.concludedAt).isNull()
    assertThat(episode.status).isEqualTo(CustodialEpisode.Status.UNLAWFULLY_AT_LARGE)
  }

  @Test
  fun `UAL custodial episode ended by subsequent release`() {
    val personIdentifier = personIdentifier()
    val start = LocalDate.now().atTime(9, 30).minusDays(90)
    val series = givenSeries(custodialSeries(personIdentifier, openedAt = start))
    val prisonOne = prison()
    val admission = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prisonOne,
        occurredAt = start,
      ),
    )
    val ual = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("UAL", "Unlawfully at large"),
        origin = prisonOne,
        destination = null,
        occurredAt = start.plusDays(4),
      ),
    )
    val release = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("RE", "Repatriated via prison transfer"),
        origin = prisonOne,
        destination = SimpleLocation("OUTSIDE"),
        occurredAt = start.plusWeeks(12),
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(1)
    with(stays.single()) {
      assertThat(arrivedAt).isEqualTo(admission.occurredAt)
      assertThat(departedAt).isEqualTo(ual.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }
    val episode = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).single()
    assertThat(episode.commencedAt).isEqualTo(admission.occurredAt)
    assertThat(episode.concludedAt).isEqualTo(release.occurredAt)
    assertThat(episode.status).isEqualTo(CustodialEpisode.Status.COMPLETED)
  }

  @Test
  fun `Death in custody recorded correctly`() {
    val personIdentifier = personIdentifier()
    val start = LocalDate.now().atTime(9, 30).minusDays(1)
    val series = givenSeries(custodialSeries(personIdentifier, openedAt = start))
    val prisonOne = prison()
    val admission = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prisonOne,
        occurredAt = start,
      ),
    )
    val death = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("DEC", "Death in custody"),
        origin = prisonOne,
        destination = null,
        occurredAt = start.plusHours(4),
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(1)
    with(stays.single()) {
      assertThat(arrivedAt).isEqualTo(admission.occurredAt)
      assertThat(departedAt).isEqualTo(death.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }
    val episode = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).single()
    assertThat(episode.commencedAt).isEqualTo(admission.occurredAt)
    assertThat(episode.concludedAt).isEqualTo(death.occurredAt)
    assertThat(episode.status).isEqualTo(CustodialEpisode.Status.DECEASED)
  }

  @Test
  fun `can handle release for merge`() {
    val personIdentifier = personIdentifier()
    val start = LocalDate.now().atTime(10, 0).minusWeeks(14)
    val prisonOne = prison()
    val seriesOne = givenSeries(
      custodialSeries(
        personIdentifier,
        openedAt = start,
        closedAt = start.plusDays(7).withHour(0).withMinute(0),
        status = CustodialSeries.Status.CLOSED,
        isActive = false,
      ),
    )
    val admissionOne = givenMovement(
      externalMovement(
        seriesOne,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prisonOne,
        occurredAt = start,
      ),
    )
    val relOne = givenMovement(
      externalMovement(
        seriesOne,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        origin = prisonOne,
        occurredAt = start.plusDays(7),
        reason = CodedReason("MRG", "Administrative release due to merge"),
      ),
    )
    val seriesTwo = givenSeries(
      custodialSeries(
        personIdentifier,
        openedAt = relOne.occurredAt.minusSeconds(30),
      ),
    )
    givenMovement(
      externalMovement(
        seriesTwo,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prisonOne,
        occurredAt = relOne.occurredAt.minusSeconds(30),
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(1)
    val stay = stays.single()
    assertThat(stay.arrivedAt).isEqualTo(admissionOne.occurredAt)
    assertThat(stay.departedAt).isNull()
    assertThat(stay.status).isEqualTo(PrisonStay.Status.RESIDENT)

    val episodes = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).reversed()
    assertThat(episodes).hasSize(1)
    val episodeOne = episodes.single()
    assertThat(episodeOne.commencedAt).isEqualTo(stay.arrivedAt)
    assertThat(episodeOne.concludedAt).isNull()
    assertThat(episodeOne.status).isEqualTo(CustodialEpisode.Status.ACTIVE)

    val journeys = journeyRepository.findAllByPersonIdentifierOrderByCommencedAtAsc(personIdentifier)
    assertThat(journeys).isEmpty()
  }

  @Test
  fun `MRG release on same series with no later movement closes stay and episode`() {
    val personIdentifier = personIdentifier()
    val start = LocalDate.now().atTime(10, 0).minusDays(3)
    val series = givenSeries(custodialSeries(personIdentifier, openedAt = start, legacyId = newId()))
    val prisonOne = prison()

    val admission = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prisonOne,
        occurredAt = start,
        legacyId = "${series.legacyId}_1",
      ),
    )
    val mrgRelease = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        origin = prisonOne,
        occurredAt = admission.occurredAt.plusHours(6),
        reason = CodedReason("MRG", "Administrative release due to merge"),
        legacyId = "${series.legacyId}_2",
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stay = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier).single()
    assertThat(stay.arrivedAt).isEqualTo(admission.occurredAt)
    assertThat(stay.departedAt).isEqualTo(mrgRelease.occurredAt)
    assertThat(stay.status).isEqualTo(PrisonStay.Status.RELEASED)

    val episode = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).single()
    assertThat(episode.commencedAt).isEqualTo(admission.occurredAt)
    assertThat(episode.concludedAt).isEqualTo(mrgRelease.occurredAt)
    assertThat(episode.status).isEqualTo(CustodialEpisode.Status.COMPLETED)
  }

  @Test
  fun `MRG release on different series with no later movement does not close stay or episode`() {
    val personIdentifier = personIdentifier()
    val start = LocalDate.now().atTime(10, 0).minusDays(7)
    val prisonOne = prison()

    val seriesOne = givenSeries(custodialSeries(personIdentifier, openedAt = start, legacyId = newId()))
    val admissionOne = givenMovement(
      externalMovement(
        seriesOne,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prisonOne,
        occurredAt = start,
        legacyId = "${seriesOne.legacyId}_1",
      ),
    )
    val seriesTwo = givenSeries(
      custodialSeries(
        personIdentifier,
        openedAt = start.plusDays(2),
        legacyId = newId(),
      ),
    )
    givenMovement(
      externalMovement(
        seriesTwo,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        origin = prisonOne,
        occurredAt = start.plusDays(2),
        reason = CodedReason("MRG", "Administrative release due to merge"),
        legacyId = "${seriesTwo.legacyId}_1",
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stay = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier).single()
    assertThat(stay.arrivedAt).isEqualTo(admissionOne.occurredAt)
    assertThat(stay.departedAt).isNull()
    assertThat(stay.status).isEqualTo(PrisonStay.Status.RESIDENT)

    val episode = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).single()
    assertThat(episode.commencedAt).isEqualTo(admissionOne.occurredAt)
    assertThat(episode.concludedAt).isNull()
    assertThat(episode.status).isEqualTo(CustodialEpisode.Status.ACTIVE)
  }

  @Test
  fun `recapture arrival after UAL restores active episode and opens new stay`() {
    val personIdentifier = personIdentifier()
    val start = LocalDate.now().atTime(9, 0).minusDays(10)
    val series = givenSeries(custodialSeries(personIdentifier, openedAt = start))
    val prisonOne = prison()
    val prisonTwo = prison()

    val admission = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prisonOne,
        occurredAt = start,
      ),
    )
    val ual = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("UAL", "Unlawfully at large"),
        origin = prisonOne,
        occurredAt = start.plusDays(2),
      ),
    )
    val recapture = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prisonTwo,
        occurredAt = ual.occurredAt.plusDays(3),
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(2)
    with(stays.first()) {
      assertThat(arrivedAt).isEqualTo(admission.occurredAt)
      assertThat(departedAt).isEqualTo(ual.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }
    with(stays.last()) {
      assertThat(prisonCode).isEqualTo(prisonTwo.code)
      assertThat(arrivedAt).isEqualTo(recapture.occurredAt)
      assertThat(departedAt).isNull()
      assertThat(status).isEqualTo(PrisonStay.Status.RESIDENT)
    }

    val episode = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).single()
    assertThat(episode.commencedAt).isEqualTo(admission.occurredAt)
    assertThat(episode.concludedAt).isNull()
    assertThat(episode.status).isEqualTo(CustodialEpisode.Status.ACTIVE)
  }

  @Test
  fun `deleting admission removes stays, episodes, and journeys`() {
    val personIdentifier = personIdentifier()
    val start = LocalDate.now().atTime(10, 0).minusDays(4)
    val series = givenSeries(custodialSeries(personIdentifier, openedAt = start))
    val prisonOne = prison()

    val admission = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prisonOne,
        occurredAt = start,
      ),
    )
    givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        origin = prisonOne,
        occurredAt = start.plusDays(2),
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))
    assertThat(stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)).hasSize(1)

    removeMovement(admission.id)
    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    assertThat(stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)).isEmpty()
    assertThat(episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier)).isEmpty()
    assertThat(journeyRepository.findAllByPersonIdentifierOrderByCommencedAtAsc(personIdentifier)).isEmpty()
  }

  @Test
  fun `absorbs overlapping arrivals and collapses duplicate releases at the same prison`() {
    val personIdentifier = personIdentifier()
    val prison = prison()
    val firstArrivalTime = LocalDateTime.of(2026, 8, 24, 11, 0)
    val secondArrivalTime = LocalDateTime.of(2026, 8, 25, 10, 0)
    val firstReleaseTime = LocalDateTime.of(2026, 8, 25, 11, 0)
    val secondReleaseTime = LocalDateTime.of(2026, 9, 12, 9, 0)

    val seriesOne = givenSeries(custodialSeries(personIdentifier, openedAt = firstArrivalTime))
    val seriesTwo = givenSeries(custodialSeries(personIdentifier, openedAt = secondArrivalTime))

    givenMovement(
      externalMovement(
        seriesOne,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prison,
        occurredAt = firstArrivalTime,
      ),
    )
    givenMovement(
      externalMovement(
        seriesTwo,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prison,
        occurredAt = secondArrivalTime,
      ),
    )
    givenMovement(
      externalMovement(
        seriesOne,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        origin = prison,
        occurredAt = firstReleaseTime,
      ),
    )
    givenMovement(
      externalMovement(
        seriesTwo,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        origin = prison,
        occurredAt = secondReleaseTime,
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(1)
    with(stays.single()) {
      assertThat(prisonCode).isEqualTo(prison.code)
      assertThat(arrivedAt).isEqualTo(firstArrivalTime)
      assertThat(departedAt).isEqualTo(firstReleaseTime)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }

    val episode = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).single()
    assertThat(episode.commencedAt).isEqualTo(firstArrivalTime)
    assertThat(episode.concludedAt).isEqualTo(firstReleaseTime)
    assertThat(episode.status).isEqualTo(CustodialEpisode.Status.COMPLETED)
  }

  @Test
  fun `records transfer instead of collapsing departures when arrival at another prison occurs in between`() {
    val personIdentifier = personIdentifier()
    val prisonOne = prison()
    val prisonTwo = prison()
    val start = LocalDate.now().atTime(9, 0).minusDays(12)
    val series = givenSeries(custodialSeries(personIdentifier, openedAt = start))

    val admissionPrisonOne = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prisonOne,
        occurredAt = start,
      ),
    )
    val departurePrisonOne = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        origin = prisonOne,
        occurredAt = admissionPrisonOne.occurredAt.plusDays(2),
      ),
    )
    val arrivalPrisonTwo = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prisonTwo,
        occurredAt = departurePrisonOne.occurredAt.plusHours(3),
      ),
    )
    val releasePrisonTwo = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        origin = prisonTwo,
        occurredAt = arrivalPrisonTwo.occurredAt.plusDays(4),
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(2)
    with(stays.first()) {
      assertThat(prisonCode).isEqualTo(prisonOne.code)
      assertThat(arrivedAt).isEqualTo(admissionPrisonOne.occurredAt)
      assertThat(departedAt).isEqualTo(departurePrisonOne.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }
    with(stays.last()) {
      assertThat(prisonCode).isEqualTo(prisonTwo.code)
      assertThat(arrivedAt).isEqualTo(arrivalPrisonTwo.occurredAt)
      assertThat(departedAt).isEqualTo(releasePrisonTwo.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }
  }

  @Test
  fun `can handle genuine release and readmission to the same prison`() {
    val personIdentifier = personIdentifier()
    val start = LocalDate.now().atTime(10, 0).minusDays(14)
    val series = givenSeries(custodialSeries(personIdentifier, openedAt = start))
    val prison = prison()
    val ad1 = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prison,
        occurredAt = start,
      ),
    )
    val rel1 = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        destination = prison,
        occurredAt = start.plusDays(1),
      ),
    )
    val ad2 = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prison,
        occurredAt = start.plusDays(3),
      ),
    )
    val rel2 = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        destination = prison,
        occurredAt = start.plusDays(4),
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(2)
    with(stays.first()) {
      assertThat(arrivedAt).isEqualTo(ad1.occurredAt)
      assertThat(departedAt).isEqualTo(rel1.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }
    with(stays.last()) {
      assertThat(arrivedAt).isEqualTo(ad2.occurredAt)
      assertThat(departedAt).isEqualTo(rel2.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }

    val episodes = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).reversed()
    assertThat(episodes).hasSize(2)
    with(episodes.first()) {
      assertThat(commencedAt).isEqualTo(ad1.occurredAt)
      assertThat(concludedAt).isEqualTo(rel1.occurredAt)
      assertThat(status).isEqualTo(CustodialEpisode.Status.COMPLETED)
    }
    with(episodes.last()) {
      assertThat(commencedAt).isEqualTo(ad2.occurredAt)
      assertThat(concludedAt).isEqualTo(rel2.occurredAt)
      assertThat(status).isEqualTo(CustodialEpisode.Status.COMPLETED)
    }

    val journeys = journeyRepository.findAllByPersonIdentifierOrderByCommencedAtAsc(personIdentifier)
    assertThat(journeys).isEmpty()
  }

  @Test
  fun `concludes journey at release and ignores late temporary absence arrival after release`() {
    val personIdentifier = personIdentifier()
    val series = givenSeries(custodialSeries(personIdentifier, openedAt = LocalDateTime.of(2009, 4, 30, 16, 5, 26)))
    val prisonOne = prison()

    val admission = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        destination = prisonOne,
        occurredAt = LocalDateTime.of(2025, 4, 30, 16, 5, 26),
      ),
    )
    val tapDep = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.TEMPORARY_ABSENCE,
        origin = prisonOne,
        scheduleReference = externalReference(ExternalReferenceEntity.TEMPORARY_ABSENCE),
        occurredAt = LocalDateTime.of(2025, 6, 4, 9, 30, 0),
      ),
    )
    val rel = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        origin = prisonOne,
        occurredAt = LocalDateTime.of(2025, 7, 3, 17, 45, 9),
      ),
    )
    givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.TEMPORARY_ABSENCE,
        destination = prisonOne,
        occurredAt = LocalDateTime.of(2025, 7, 3, 17, 45, 52),
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(1)
    with(stays.single()) {
      assertThat(arrivedAt).isEqualTo(admission.occurredAt)
      assertThat(departedAt).isEqualTo(rel.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }

    val episode = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).single()
    assertThat(episode.commencedAt).isEqualTo(admission.occurredAt)
    assertThat(episode.concludedAt).isEqualTo(rel.occurredAt)
    assertThat(episode.status).isEqualTo(CustodialEpisode.Status.COMPLETED)

    val journeys = journeyRepository.findAllByPersonIdentifierOrderByCommencedAtAsc(personIdentifier)
    assertThat(journeys).hasSize(1)
    with(journeys.single()) {
      assertThat(type).isEqualTo(ExternalJourney.Type.TEMPORARY_ABSENCE)
      assertThat(externalReference).isEqualTo(tapDep.scheduleReference!!)
      assertThat(commencedAt).isEqualTo(tapDep.occurredAt)
      assertThat(concludedAt).isEqualTo(rel.occurredAt)
      assertThat(origin).isEqualTo(prisonOne.code)
      assertThat(destination).isNull()
    }
  }

  @Test
  fun `final MRG release after booking merge closes stay and episode`() {
    val personIdentifier = personIdentifier()
    val prisonOne = prison()

    val seriesOne = givenSeries(
      custodialSeries(
        personIdentifier,
        openedAt = LocalDateTime.of(2024, 11, 15, 14, 18, 41),
        closedAt = LocalDateTime.of(2025, 7, 18, 14, 31, 27),
        status = CustodialSeries.Status.CLOSED,
        isActive = false,
        legacyId = newId(),
      ),
    )
    val seriesTwo = givenSeries(
      custodialSeries(
        personIdentifier,
        openedAt = LocalDateTime.of(2024, 11, 20, 18, 18, 6),
        legacyId = newId(),
      ),
    )

    // Episode 1: 2024-11-15 to 2025-07-18 (includes merge and court round trip)
    val ep1Admission = givenMovement(
      externalMovement(
        seriesOne,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("N", "Unconvicted Remand"),
        destination = prisonOne,
        occurredAt = LocalDateTime.of(2024, 11, 15, 14, 18, 41),
        legacyId = "${seriesOne.legacyId}_1",
      ),
    )
    givenMovement(
      externalMovement(
        seriesTwo,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("L", "Licence Revokee"),
        destination = prisonOne,
        occurredAt = LocalDateTime.of(2024, 11, 20, 18, 18, 6),
        legacyId = "${seriesTwo.legacyId}_1",
      ),
    )
    givenMovement(
      externalMovement(
        seriesOne,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("MRG", "Administrative Release due to Merge"),
        origin = prisonOne,
        occurredAt = LocalDateTime.of(2024, 11, 20, 18, 18, 47),
        legacyId = "${seriesOne.legacyId}_2",
      ),
    )
    givenMovement(
      externalMovement(
        seriesTwo,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.COURT_APPEARANCE,
        reason = CodedReason("SENT", "Sentencing"),
        origin = prisonOne,
        scheduleReference = externalReference(ExternalReferenceEntity.COURT_APPEARANCE),
        occurredAt = LocalDateTime.of(2025, 7, 4, 9, 9, 0),
        legacyId = "${seriesTwo.legacyId}_2",
      ),
    )
    givenMovement(
      externalMovement(
        seriesTwo,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.COURT_APPEARANCE,
        reason = CodedReason("SENT", "Sentencing"),
        destination = prisonOne,
        occurredAt = LocalDateTime.of(2025, 7, 4, 15, 6, 0),
        legacyId = "${seriesTwo.legacyId}_3",
      ),
    )
    val ep1Release = givenMovement(
      externalMovement(
        seriesTwo,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("CR", "CONDITIONAL RELEASE"),
        origin = prisonOne,
        occurredAt = LocalDateTime.of(2025, 7, 18, 14, 31, 27),
        legacyId = "${seriesTwo.legacyId}_4",
      ),
    )

    // Episode 2: 2025-07-28 to 2026-02-24 (booking merge, then final MRG release)
    val seriesThree = givenSeries(
      custodialSeries(
        personIdentifier,
        openedAt = LocalDateTime.of(2025, 7, 28, 14, 25, 46),
        closedAt = LocalDateTime.of(2025, 7, 29, 9, 43, 22),
        status = CustodialSeries.Status.CLOSED,
        isActive = false,
        legacyId = newId(),
      ),
    )
    val ep2Admission = givenMovement(
      externalMovement(
        seriesThree,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("N", "Unconvicted Remand"),
        destination = prisonOne,
        occurredAt = LocalDateTime.of(2025, 7, 28, 14, 25, 46),
        legacyId = "${seriesThree.legacyId}_1",
      ),
    )
    givenMovement(
      externalMovement(
        seriesThree,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("MRG", "Administrative Release due to Merge"),
        origin = prisonOne,
        occurredAt = LocalDateTime.of(2025, 7, 29, 9, 43, 22),
        legacyId = "${seriesThree.legacyId}_2",
      ),
    )
    givenMovement(
      externalMovement(
        seriesTwo,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("L", "Licence Revokee"),
        destination = prisonOne,
        occurredAt = LocalDateTime.of(2025, 7, 29, 9, 43, 33),
        legacyId = "${seriesTwo.legacyId}_5",
      ),
    )
    givenMovement(
      externalMovement(
        seriesTwo,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.COURT_APPEARANCE,
        reason = CodedReason("CRT", "Court Appearance"),
        origin = prisonOne,
        scheduleReference = externalReference(ExternalReferenceEntity.COURT_APPEARANCE),
        occurredAt = LocalDateTime.of(2026, 1, 20, 7, 56, 0),
        legacyId = "${seriesTwo.legacyId}_10",
      ),
    )
    givenMovement(
      externalMovement(
        seriesTwo,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.COURT_APPEARANCE,
        reason = CodedReason("CRT", "Court Appearance"),
        destination = prisonOne,
        occurredAt = LocalDateTime.of(2026, 1, 20, 15, 34, 0),
        legacyId = "${seriesTwo.legacyId}_11",
      ),
    )
    val finalMrgRelease = givenMovement(
      externalMovement(
        seriesTwo,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("MRG", "Administrative Release due to Merge"),
        origin = prisonOne,
        occurredAt = LocalDateTime.of(2026, 2, 24, 13, 51, 46),
        legacyId = "${seriesTwo.legacyId}_12",
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(2)
    with(stays.first()) {
      assertThat(arrivedAt).isEqualTo(ep1Admission.occurredAt)
      assertThat(departedAt).isEqualTo(ep1Release.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }
    with(stays.last()) {
      assertThat(arrivedAt).isEqualTo(ep2Admission.occurredAt)
      assertThat(departedAt).isEqualTo(finalMrgRelease.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }

    val episodes = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).reversed()
    assertThat(episodes).hasSize(2)
    with(episodes.first()) {
      assertThat(commencedAt).isEqualTo(ep1Admission.occurredAt)
      assertThat(concludedAt).isEqualTo(ep1Release.occurredAt)
      assertThat(status).isEqualTo(CustodialEpisode.Status.COMPLETED)
    }
    with(episodes.last()) {
      assertThat(commencedAt).isEqualTo(ep2Admission.occurredAt)
      assertThat(concludedAt).isEqualTo(finalMrgRelease.occurredAt)
      assertThat(status).isEqualTo(CustodialEpisode.Status.COMPLETED)
    }
  }

  @Test
  fun `out-of-order movements before admission are reconciled when admission arrives later`() {
    val personIdentifier = personIdentifier()
    val prisonOne = prison()
    val court = court()
    val series = givenSeries(
      custodialSeries(
        personIdentifier,
        openedAt = LocalDateTime.of(2026, 9, 2, 16, 31, 49),
      ),
    )

    // 1. Out-of-order court appearance arrives before the initial admission, triggering a partial refresh
    val courtDepOne = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.COURT_APPEARANCE,
        reason = CodedReason("CRT", "Court Appearance"),
        origin = prisonOne,
        destination = court,
        scheduleReference = externalReference(ExternalReferenceEntity.COURT_APPEARANCE),
        occurredAt = LocalDateTime.of(2026, 10, 23, 9, 0),
      ),
    )
    val courtArrOne = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.COURT_APPEARANCE,
        reason = CodedReason("CRT", "Court Appearance"),
        origin = court,
        destination = prisonOne,
        occurredAt = LocalDateTime.of(2026, 10, 23, 12, 0),
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier, courtDepOne.occurredAt))

    assertThat(stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)).isEmpty()
    assertThat(episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier)).isEmpty()
    assertThat(journeyRepository.findAllByPersonIdentifierOrderByCommencedAtAsc(personIdentifier)).isNotEmpty()

    // 2. Backdated admission and additional court movements arrive; refresh triggers full rebuild
    val admission = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("N", "Unconvicted Remand"),
        origin = court,
        destination = prisonOne,
        occurredAt = LocalDateTime.of(2026, 9, 2, 16, 30),
      ),
    )
    val courtDepTwo = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.COURT_APPEARANCE,
        reason = CodedReason("CRT", "Court Appearance"),
        origin = prisonOne,
        destination = court,
        scheduleReference = externalReference(ExternalReferenceEntity.COURT_APPEARANCE),
        occurredAt = LocalDateTime.of(2026, 11, 16, 9, 0),
      ),
    )
    val courtArrTwo = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.COURT_APPEARANCE,
        reason = CodedReason("CRT", "Court Appearance"),
        origin = court,
        destination = prisonOne,
        occurredAt = LocalDateTime.of(2026, 11, 16, 17, 0),
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier, admission.occurredAt))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(1)
    with(stays.single()) {
      assertThat(prisonCode).isEqualTo(prisonOne.code)
      assertThat(arrivedAt).isEqualTo(admission.occurredAt)
      assertThat(departedAt).isNull()
      assertThat(status).isEqualTo(PrisonStay.Status.RESIDENT)
    }

    val episode = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).single()
    assertThat(episode.commencedAt).isEqualTo(admission.occurredAt)
    assertThat(episode.concludedAt).isNull()
    assertThat(episode.status).isEqualTo(CustodialEpisode.Status.ACTIVE)

    val journeys = journeyRepository.findAllByPersonIdentifierOrderByCommencedAtAsc(personIdentifier)
    assertThat(journeys).hasSize(2)
    assertThat(journeys.map { it.commencedAt }).containsExactly(courtDepOne.occurredAt, courtDepTwo.occurredAt)
    assertThat(journeys.map { it.concludedAt }).containsExactly(courtArrOne.occurredAt, courtArrTwo.occurredAt)
  }

  @Test
  fun `closes episode on same-booking MRG release paired with same-timestamp transfer arrival`() {
    val personIdentifier = personIdentifier()
    val start = LocalDateTime.of(2011, 11, 11, 19, 30)
    val series = givenSeries(custodialSeries(personIdentifier, openedAt = start, legacyId = newId()))
    val prisonOne = prison()
    val prisonTwo = prison()

    val admission = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("W", "Detention in a YOI"),
        destination = prisonOne,
        occurredAt = start,
        legacyId = "${series.legacyId}_1",
      ),
    )
    val trDep = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.TRANSFER,
        reason = CodedReason("NOTR", "Normal Transfer"),
        origin = prisonOne,
        destination = prisonTwo,
        occurredAt = LocalDateTime.of(2011, 11, 18, 12, 0),
        legacyId = "${series.legacyId}_2",
      ),
    )
    val mergeTimestamp = LocalDateTime.of(2019, 8, 28, 22, 30)
    givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("TRN", "TRANSFER"),
        origin = prisonOne,
        destination = prisonTwo,
        occurredAt = mergeTimestamp,
        legacyId = "${series.legacyId}_3",
      ),
    )
    givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("MRG", "Administrative Release due to Merge"),
        origin = prisonTwo,
        occurredAt = mergeTimestamp,
        legacyId = "${series.legacyId}_4",
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(1)
    with(stays.single()) {
      assertThat(arrivedAt).isEqualTo(admission.occurredAt)
      assertThat(departedAt).isEqualTo(trDep.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.TRANSFERRED_OUT)
    }

    val episode = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).single()
    assertThat(episode.commencedAt).isEqualTo(admission.occurredAt)
    assertThat(episode.concludedAt).isEqualTo(mergeTimestamp)
    assertThat(episode.status).isEqualTo(CustodialEpisode.Status.COMPLETED)

    val journeys = journeyRepository.findAllByPersonIdentifierOrderByCommencedAtAsc(personIdentifier)
    assertThat(journeys).hasSize(1)
    with(journeys.single()) {
      assertThat(type).isEqualTo(ExternalJourney.Type.TRANSFER)
      assertThat(status).isEqualTo(ExternalJourney.Status.COMPLETED)
      assertThat(commencedAt).isEqualTo(trDep.occurredAt)
      assertThat(concludedAt).isEqualTo(mergeTimestamp)
      assertThat(origin).isEqualTo(prisonOne.code)
      assertThat(destination).isEqualTo(prisonTwo.code)
    }
  }

  @Test
  fun `creates new final episode when amended release and trailing return occur`() {
    val personIdentifier = personIdentifier()
    val start = LocalDateTime.of(2023, 3, 10, 17, 0)
    val series = givenSeries(custodialSeries(personIdentifier, openedAt = start, legacyId = newId()))
    val prisonOne = prison()
    val prisonTwo = prison()
    val prisonThree = prison()

    val admission = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("I", "Imprisonment Without Option"),
        destination = prisonOne,
        occurredAt = start,
        legacyId = "${series.legacyId}_1",
      ),
    )
    val trDepOne = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.TRANSFER,
        reason = CodedReason("NOTR", "Normal Transfer"),
        origin = prisonOne,
        destination = prisonTwo,
        occurredAt = LocalDateTime.of(2023, 3, 21, 12, 30),
        legacyId = "${series.legacyId}_2",
      ),
    )
    val trArrTwo = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("INT", "Transfer In from Other Establishment"),
        origin = prisonOne,
        destination = prisonTwo,
        occurredAt = LocalDateTime.of(2023, 3, 21, 14, 30),
        legacyId = "${series.legacyId}_3",
      ),
    )
    val trDepTwo = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.TRANSFER,
        reason = CodedReason("NOTR", "Normal Transfer"),
        origin = prisonTwo,
        destination = prisonThree,
        occurredAt = LocalDateTime.of(2023, 10, 20, 11, 30),
        legacyId = "${series.legacyId}_4",
      ),
    )
    val trArrThree = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("INT", "Transfer In from Other Establishment"),
        origin = prisonTwo,
        destination = prisonThree,
        occurredAt = LocalDateTime.of(2023, 10, 20, 15, 0),
        legacyId = "${series.legacyId}_5",
      ),
    )
    val originalRelease = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("CR", "CONDITIONAL RELEASE"),
        origin = prisonThree,
        destination = SimpleLocation("OUTSIDE"),
        occurredAt = LocalDateTime.of(2023, 12, 13, 10, 0),
        legacyId = "${series.legacyId}_6",
      ),
    )
    val amendedRelease = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("HR", "HDC Conditional Release"),
        origin = prisonThree,
        destination = SimpleLocation("OUTSIDE"),
        occurredAt = LocalDateTime.of(2023, 12, 20, 19, 30, 13),
        legacyId = "${series.legacyId}_8",
      ),
    )
    val outOfOrderAdmission = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("R", "Returns"),
        origin = SimpleLocation("208 Lewisham High Street"),
        destination = prisonThree,
        occurredAt = LocalDateTime.of(2023, 12, 20, 19, 30, 20),
        legacyId = "${series.legacyId}_7",
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(4)
    with(stays[0]) {
      assertThat(prisonCode).isEqualTo(prisonOne.code)
      assertThat(arrivedAt).isEqualTo(admission.occurredAt)
      assertThat(departedAt).isEqualTo(trDepOne.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.TRANSFERRED_OUT)
    }
    with(stays[1]) {
      assertThat(prisonCode).isEqualTo(prisonTwo.code)
      assertThat(arrivedAt).isEqualTo(trArrTwo.occurredAt)
      assertThat(departedAt).isEqualTo(trDepTwo.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.TRANSFERRED_OUT)
    }
    with(stays[2]) {
      assertThat(prisonCode).isEqualTo(prisonThree.code)
      assertThat(arrivedAt).isEqualTo(trArrThree.occurredAt)
      assertThat(departedAt).isEqualTo(originalRelease.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }
    with(stays[3]) {
      assertThat(prisonCode).isEqualTo(prisonThree.code)
      assertThat(arrivedAt).isEqualTo(amendedRelease.occurredAt)
      assertThat(departedAt).isEqualTo(outOfOrderAdmission.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }

    val episodes = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).reversed()
    assertThat(episodes).hasSize(2)
    with(episodes.first()) {
      assertThat(commencedAt).isEqualTo(admission.occurredAt)
      assertThat(concludedAt).isEqualTo(originalRelease.occurredAt)
      assertThat(status).isEqualTo(CustodialEpisode.Status.COMPLETED)
    }
    with(episodes.last()) {
      assertThat(commencedAt).isEqualTo(amendedRelease.occurredAt)
      assertThat(concludedAt).isEqualTo(outOfOrderAdmission.occurredAt)
      assertThat(status).isEqualTo(CustodialEpisode.Status.COMPLETED)
    }

    val journeys = journeyRepository.findAllByPersonIdentifierOrderByCommencedAtAsc(personIdentifier)
    assertThat(journeys).hasSize(2)
    assertThat(journeys.map { it.type }).containsExactly(
      ExternalJourney.Type.TRANSFER,
      ExternalJourney.Type.TRANSFER,
    )
  }

  @Test
  fun `closes episode when an earlier overlapping booking was abandoned without a release`() {
    val personIdentifier = personIdentifier()
    val prisonOne = prison()
    val prisonTwo = prison()

    // Episode 1: Two overlapping bookings arrive together, one is abandoned after transfer
    val ep1Start = LocalDateTime.of(2010, 2, 11, 15, 50)
    val primarySeries = givenSeries(custodialSeries(personIdentifier, openedAt = ep1Start, legacyId = newId()))
    val abandonedSeries = givenSeries(custodialSeries(personIdentifier, openedAt = ep1Start, legacyId = newId()))

    val ep1Admission = givenMovement(
      externalMovement(
        primarySeries,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("I", "Imprisonment Without Option"),
        destination = prisonOne,
        occurredAt = ep1Start,
        legacyId = "${primarySeries.legacyId}_1",
      ),
    )
    givenMovement(
      externalMovement(
        abandonedSeries,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("I", "Imprisonment Without Option"),
        destination = prisonOne,
        occurredAt = ep1Start,
        legacyId = "${abandonedSeries.legacyId}_1",
      ),
    )
    val trDep = givenMovement(
      externalMovement(
        primarySeries,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.TRANSFER,
        reason = CodedReason("NOTR", "Normal Transfer"),
        origin = prisonOne,
        destination = prisonTwo,
        occurredAt = LocalDateTime.of(2011, 4, 28, 10, 0),
        legacyId = "${primarySeries.legacyId}_2",
      ),
    )
    givenMovement(
      externalMovement(
        abandonedSeries,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.TRANSFER,
        reason = CodedReason("NOTR", "Normal Transfer"),
        origin = prisonOne,
        destination = prisonTwo,
        occurredAt = LocalDateTime.of(2011, 4, 28, 11, 0),
        legacyId = "${abandonedSeries.legacyId}_3",
      ),
    )
    val trArr = givenMovement(
      externalMovement(
        primarySeries,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("INT", "Transfer In from Other Establishment"),
        origin = prisonOne,
        destination = prisonTwo,
        occurredAt = LocalDateTime.of(2011, 5, 3, 9, 30),
        legacyId = "${primarySeries.legacyId}_3",
      ),
    )
    val ep1Release = givenMovement(
      externalMovement(
        primarySeries,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("CR", "CONDITIONAL RELEASE"),
        origin = prisonTwo,
        destination = SimpleLocation("OUTSIDE"),
        occurredAt = LocalDateTime.of(2012, 11, 9, 9, 0),
        legacyId = "${primarySeries.legacyId}_4",
      ),
    )

    // Episode 2: Subsequent booking with recall and post-recall release
    val ep2Start = LocalDateTime.of(2024, 7, 22, 18, 0)
    val laterSeries = givenSeries(custodialSeries(personIdentifier, openedAt = ep2Start, legacyId = newId()))

    val ep2Admission = givenMovement(
      externalMovement(
        laterSeries,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("V", "Convicted Unsentenced"),
        destination = prisonOne,
        occurredAt = ep2Start,
        legacyId = "${laterSeries.legacyId}_1",
      ),
    )
    val ep2InitialRelease = givenMovement(
      externalMovement(
        laterSeries,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("CR", "CONDITIONAL RELEASE"),
        origin = prisonOne,
        destination = SimpleLocation("OUTSIDE"),
        occurredAt = LocalDateTime.of(2025, 3, 20, 10, 15),
        legacyId = "${laterSeries.legacyId}_2",
      ),
    )
    val ep3Recall = givenMovement(
      externalMovement(
        laterSeries,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("L", "Licence Revokee"),
        destination = prisonOne,
        occurredAt = LocalDateTime.of(2025, 12, 1, 13, 46),
        legacyId = "${laterSeries.legacyId}_3",
      ),
    )
    val ep3Release = givenMovement(
      externalMovement(
        laterSeries,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("PD", "Post Recall Release"),
        origin = prisonOne,
        destination = SimpleLocation("OUTSIDE"),
        occurredAt = LocalDateTime.of(2025, 12, 23, 10, 18),
        legacyId = "${laterSeries.legacyId}_4",
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(4)
    with(stays[0]) {
      assertThat(prisonCode).isEqualTo(prisonOne.code)
      assertThat(arrivedAt).isEqualTo(ep1Admission.occurredAt)
      assertThat(departedAt).isEqualTo(trDep.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.TRANSFERRED_OUT)
    }
    with(stays[1]) {
      assertThat(prisonCode).isEqualTo(prisonTwo.code)
      assertThat(arrivedAt).isEqualTo(trArr.occurredAt)
      assertThat(departedAt).isEqualTo(ep1Release.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }
    with(stays[2]) {
      assertThat(prisonCode).isEqualTo(prisonOne.code)
      assertThat(arrivedAt).isEqualTo(ep2Admission.occurredAt)
      assertThat(departedAt).isEqualTo(ep2InitialRelease.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }
    with(stays[3]) {
      assertThat(prisonCode).isEqualTo(prisonOne.code)
      assertThat(arrivedAt).isEqualTo(ep3Recall.occurredAt)
      assertThat(departedAt).isEqualTo(ep3Release.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }

    val episodes = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).reversed()
    assertThat(episodes).hasSize(3)
    with(episodes[0]) {
      assertThat(commencedAt).isEqualTo(ep1Admission.occurredAt)
      assertThat(concludedAt).isEqualTo(ep1Release.occurredAt)
      assertThat(status).isEqualTo(CustodialEpisode.Status.COMPLETED)
    }
    with(episodes[1]) {
      assertThat(commencedAt).isEqualTo(ep2Admission.occurredAt)
      assertThat(concludedAt).isEqualTo(ep2InitialRelease.occurredAt)
      assertThat(status).isEqualTo(CustodialEpisode.Status.COMPLETED)
    }
    with(episodes[2]) {
      assertThat(commencedAt).isEqualTo(ep3Recall.occurredAt)
      assertThat(concludedAt).isEqualTo(ep3Release.occurredAt)
      assertThat(status).isEqualTo(CustodialEpisode.Status.COMPLETED)
    }
  }

  @Test
  fun `opens new episode and stay when release is closely followed by readmission on same booking`() {
    val personIdentifier = personIdentifier()
    val start = LocalDateTime.of(2024, 5, 10, 10, 0)
    val series = givenSeries(custodialSeries(personIdentifier, openedAt = start, legacyId = newId()))
    val prison = prison()

    val admission = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("I", "Imprisonment Without Option"),
        destination = prison,
        occurredAt = start,
        legacyId = "${series.legacyId}_1",
      ),
    )
    val mistakenRelease = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("CR", "CONDITIONAL RELEASE"),
        origin = prison,
        destination = SimpleLocation("OUTSIDE"),
        occurredAt = LocalDateTime.of(2024, 5, 10, 14, 0),
        legacyId = "${series.legacyId}_2",
      ),
    )
    val readmission = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("R", "Returns"),
        origin = SimpleLocation("OUTSIDE"),
        destination = prison,
        occurredAt = LocalDateTime.of(2024, 5, 10, 14, 30),
        legacyId = "${series.legacyId}_3",
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(2)
    with(stays[0]) {
      assertThat(prisonCode).isEqualTo(prison.code)
      assertThat(arrivedAt).isEqualTo(admission.occurredAt)
      assertThat(departedAt).isEqualTo(mistakenRelease.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }
    with(stays[1]) {
      assertThat(prisonCode).isEqualTo(prison.code)
      assertThat(arrivedAt).isEqualTo(readmission.occurredAt)
      assertThat(departedAt).isNull()
      assertThat(status).isEqualTo(PrisonStay.Status.RESIDENT)
    }

    val episodes = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).reversed()
    assertThat(episodes).hasSize(2)
    with(episodes[0]) {
      assertThat(commencedAt).isEqualTo(admission.occurredAt)
      assertThat(concludedAt).isEqualTo(mistakenRelease.occurredAt)
      assertThat(status).isEqualTo(CustodialEpisode.Status.COMPLETED)
    }
    with(episodes[1]) {
      assertThat(commencedAt).isEqualTo(readmission.occurredAt)
      assertThat(concludedAt).isNull()
      assertThat(status).isEqualTo(CustodialEpisode.Status.ACTIVE)
    }
  }

  @Test
  fun `closes stay and episode on genuine release when an overlapping series has a trailing MRG release`() {
    val personIdentifier = personIdentifier()
    val prisonOne = prison()
    val prisonTwo = prison()
    val ghostPrison = prison("ZZGHI")
    val start = LocalDateTime.of(2009, 8, 3, 20, 30)
    val primarySeries = givenSeries(custodialSeries(personIdentifier, openedAt = start, legacyId = newId()))
    val mergedSeries = givenSeries(custodialSeries(personIdentifier, openedAt = start, legacyId = newId()))

    val admission = givenMovement(
      externalMovement(
        primarySeries,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("N", "Unconvicted Remand"),
        destination = prisonOne,
        occurredAt = start,
        legacyId = "${primarySeries.legacyId}_1",
      ),
    )
    givenMovement(
      externalMovement(
        mergedSeries,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("N", "Unconvicted Remand"),
        destination = prisonOne,
        occurredAt = start,
        legacyId = "${mergedSeries.legacyId}_1",
      ),
    )
    val trDep = givenMovement(
      externalMovement(
        primarySeries,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.TRANSFER,
        reason = CodedReason("NOTR", "Normal Transfer"),
        origin = prisonOne,
        destination = prisonTwo,
        occurredAt = LocalDateTime.of(2009, 10, 30, 13, 15),
        legacyId = "${primarySeries.legacyId}_2",
      ),
    )
    val trArr = givenMovement(
      externalMovement(
        primarySeries,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("INT", "Transfer In from Other Establishment"),
        origin = prisonOne,
        destination = prisonTwo,
        occurredAt = LocalDateTime.of(2009, 10, 30, 16, 30),
        legacyId = "${primarySeries.legacyId}_3",
      ),
    )

    val conditionalRelease = givenMovement(
      externalMovement(
        primarySeries,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("CR", "CONDITIONAL RELEASE"),
        origin = prisonTwo,
        destination = SimpleLocation("OUTSIDE"),
        occurredAt = LocalDateTime.of(2011, 2, 2, 10, 0),
        legacyId = "${primarySeries.legacyId}_4",
      ),
    )

    givenMovement(
      externalMovement(
        mergedSeries,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("MRG", "Administrative Release due to Merge"),
        origin = ghostPrison,
        destination = SimpleLocation("OUTSIDE"),
        occurredAt = LocalDateTime.of(2011, 5, 18, 11, 0),
        legacyId = "${mergedSeries.legacyId}_2",
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(2)
    with(stays[0]) {
      assertThat(prisonCode).isEqualTo(prisonOne.code)
      assertThat(arrivedAt).isEqualTo(admission.occurredAt)
      assertThat(departedAt).isEqualTo(trDep.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.TRANSFERRED_OUT)
    }
    with(stays[1]) {
      assertThat(prisonCode).isEqualTo(prisonTwo.code)
      assertThat(arrivedAt).isEqualTo(trArr.occurredAt)
      assertThat(departedAt).isEqualTo(conditionalRelease.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }

    val episode = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).single()
    assertThat(episode.commencedAt).isEqualTo(admission.occurredAt)
    assertThat(episode.concludedAt).isEqualTo(conditionalRelease.occurredAt)
    assertThat(episode.status).isEqualTo(CustodialEpisode.Status.COMPLETED)
  }

  @Test
  fun `keeps active stay and episode starting at evening arrival after morning MRG release on same day`() {
    val personIdentifier = personIdentifier()
    val prison = prison()
    val admissionTime = LocalDateTime.of(2026, 10, 14, 9, 50)
    val mrgReleaseTime = LocalDateTime.of(2026, 10, 14, 9, 55)
    val eveningAdmissionTime = LocalDateTime.of(2026, 10, 14, 18, 15)

    val series = givenSeries(
      custodialSeries(
        personIdentifier,
        openedAt = LocalDateTime.of(2016, 2, 5, 19, 25),
        legacyId = newId(),
      ),
    )

    givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("L", "Licence Revokee"),
        destination = prison,
        occurredAt = admissionTime,
        legacyId = "${series.legacyId}_99",
      ),
    )
    givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("MRG", "Administrative Release due to Merge"),
        origin = prison,
        destination = SimpleLocation("OUTSIDE"),
        occurredAt = mrgReleaseTime,
        legacyId = "${series.legacyId}_100",
      ),
    )
    givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("L", "Licence Revokee"),
        destination = prison,
        occurredAt = eveningAdmissionTime,
        legacyId = "${series.legacyId}_101",
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(1)
    with(stays.single()) {
      assertThat(prisonCode).isEqualTo(prison.code)
      assertThat(arrivedAt).isEqualTo(admissionTime)
      assertThat(departedAt).isNull()
      assertThat(status).isEqualTo(PrisonStay.Status.RESIDENT)
    }

    val episodes = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier)
    assertThat(episodes).hasSize(1)
    with(episodes.single()) {
      assertThat(commencedAt).isEqualTo(admissionTime)
      assertThat(concludedAt).isNull()
      assertThat(status).isEqualTo(CustodialEpisode.Status.ACTIVE)
    }
  }

  @Test
  fun `closes stay and episode when non-merge release is followed only by merged MRG releases`() {
    val personIdentifier = personIdentifier()
    val prisonOne = prison()
    val prisonTwo = prison()
    val ghostPrison = prison("ZZGHI")

    val start = LocalDateTime.of(2009, 10, 26, 21, 0)
    val seriesA = givenSeries(custodialSeries(personIdentifier, openedAt = start, legacyId = newId()))
    val seriesB = givenSeries(custodialSeries(personIdentifier, openedAt = start, legacyId = newId()))

    givenMovement(
      externalMovement(
        seriesA,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("L", "Licence Revokee"),
        destination = prisonOne,
        occurredAt = start,
        legacyId = "${seriesA.legacyId}_1",
      ),
    )
    givenMovement(
      externalMovement(
        seriesB,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("L", "Licence Revokee"),
        destination = prisonOne,
        occurredAt = start,
        legacyId = "${seriesB.legacyId}_1",
      ),
    )

    val trDep = givenMovement(
      externalMovement(
        seriesA,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.TRANSFER,
        reason = CodedReason("NOTR", "Normal Transfer"),
        origin = prisonOne,
        destination = prisonTwo,
        occurredAt = LocalDateTime.of(2009, 11, 27, 9, 45),
        legacyId = "${seriesA.legacyId}_2",
      ),
    )
    val trArr = givenMovement(
      externalMovement(
        seriesA,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("INT", "Transfer In from Other Establishment"),
        origin = prisonOne,
        destination = prisonTwo,
        occurredAt = LocalDateTime.of(2009, 11, 27, 13, 0),
        legacyId = "${seriesA.legacyId}_3",
      ),
    )

    val releaseTime = LocalDateTime.of(2010, 6, 8, 12, 0)
    givenMovement(
      externalMovement(
        seriesA,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("CR", "CONDITIONAL RELEASE"),
        origin = prisonTwo,
        destination = SimpleLocation("OUTSIDE"),
        occurredAt = releaseTime,
        legacyId = "${seriesA.legacyId}_4",
      ),
    )

    val mrgTime = LocalDateTime.of(2011, 5, 16, 13, 15)
    givenMovement(
      externalMovement(
        seriesA,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("MRG", "Administrative Release due to Merge"),
        origin = ghostPrison,
        destination = SimpleLocation("OUTSIDE"),
        occurredAt = mrgTime,
        legacyId = "${seriesA.legacyId}_5",
      ),
    )
    givenMovement(
      externalMovement(
        seriesB,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("MRG", "Administrative Release due to Merge"),
        origin = ghostPrison,
        destination = SimpleLocation("OUTSIDE"),
        occurredAt = mrgTime,
        legacyId = "${seriesB.legacyId}_2",
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(2)
    with(stays[0]) {
      assertThat(arrivedAt).isEqualTo(start)
      assertThat(departedAt).isEqualTo(trDep.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.TRANSFERRED_OUT)
    }
    with(stays[1]) {
      assertThat(arrivedAt).isEqualTo(trArr.occurredAt)
      assertThat(departedAt).isEqualTo(releaseTime)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }

    val episode = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).single()
    assertThat(episode.commencedAt).isEqualTo(start)
    assertThat(episode.concludedAt).isEqualTo(releaseTime)
    assertThat(episode.status).isEqualTo(CustodialEpisode.Status.COMPLETED)
  }

  @Test
  fun `creates new stay and episode on admission after hospital discharge and conditional release`() {
    val personIdentifier = personIdentifier()
    val prisonOne = prison()
    val prisonTwo = prison()
    val series = givenSeries(
      custodialSeries(
        personIdentifier,
        openedAt = LocalDateTime.of(2018, 10, 24, 13, 0),
        legacyId = newId(),
      ),
    )

    val initialAdmission = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("INT", "Transfer In from Other Establishment"),
        destination = prisonOne,
        occurredAt = LocalDateTime.of(2018, 10, 24, 13, 0),
        legacyId = "${series.legacyId}_21",
      ),
    )
    val hospitalDischarge = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("HP", "Final Discharge to Hospital-Psychiatric"),
        origin = prisonOne,
        destination = SimpleLocation("RAMTON"),
        occurredAt = LocalDateTime.of(2022, 12, 1, 12, 45),
        legacyId = "${series.legacyId}_22",
      ),
    )
    givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("CR", "CONDITIONAL RELEASE"),
        origin = SimpleLocation("RAMTON"),
        destination = SimpleLocation("OUTSIDE"),
        occurredAt = LocalDateTime.of(2026, 7, 24, 15, 15),
        legacyId = "${series.legacyId}_23",
      ),
    )
    val readmission = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("I", "Imprisonment Without Option"),
        origin = SimpleLocation("RAMTON"),
        destination = prisonTwo,
        occurredAt = LocalDateTime.of(2026, 7, 24, 15, 45),
        legacyId = "${series.legacyId}_24",
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(2)
    with(stays.first()) {
      assertThat(prisonCode).isEqualTo(prisonOne.code)
      assertThat(arrivedAt).isEqualTo(initialAdmission.occurredAt)
      assertThat(departedAt).isEqualTo(hospitalDischarge.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }
    with(stays.last()) {
      assertThat(prisonCode).isEqualTo(prisonTwo.code)
      assertThat(arrivedAt).isEqualTo(readmission.occurredAt)
      assertThat(departedAt).isNull()
      assertThat(status).isEqualTo(PrisonStay.Status.RESIDENT)
    }

    val episodes = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).reversed()
    assertThat(episodes).hasSize(2)
    with(episodes.first()) {
      assertThat(commencedAt).isEqualTo(initialAdmission.occurredAt)
      assertThat(concludedAt).isEqualTo(hospitalDischarge.occurredAt)
      assertThat(status).isEqualTo(CustodialEpisode.Status.COMPLETED)
    }
    with(episodes.last()) {
      assertThat(commencedAt).isEqualTo(readmission.occurredAt)
      assertThat(concludedAt).isNull()
      assertThat(status).isEqualTo(CustodialEpisode.Status.ACTIVE)
    }
  }

  @Test
  fun `ignores MRG release when another booking is open in the same episode`() {
    val personIdentifier = personIdentifier()
    val prison = prison()

    val arrivalTime = LocalDateTime.of(2026, 5, 27, 13, 15)
    val mrgReleaseTime = LocalDateTime.of(2026, 5, 28, 15, 45)

    val seriesOne = givenSeries(
      custodialSeries(
        personIdentifier,
        openedAt = arrivalTime,
        legacyId = newId(),
      ),
    )
    val seriesTwo = givenSeries(
      custodialSeries(
        personIdentifier,
        openedAt = arrivalTime,
        legacyId = newId(),
      ),
    )

    givenMovement(
      externalMovement(
        seriesOne,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("INTER", "Intermittent Custody"),
        destination = prison,
        occurredAt = arrivalTime,
        legacyId = "${seriesOne.legacyId}_1",
      ),
    )
    givenMovement(
      externalMovement(
        seriesTwo,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("INTER", "Intermittent Custody"),
        destination = prison,
        occurredAt = arrivalTime,
        legacyId = "${seriesTwo.legacyId}_1",
      ),
    )
    givenMovement(
      externalMovement(
        seriesOne,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("MRG", "Administrative Release due to Merge"),
        origin = prison,
        destination = SimpleLocation("OUTSIDE"),
        occurredAt = mrgReleaseTime,
        legacyId = "${seriesOne.legacyId}_2",
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(1)
    with(stays.single()) {
      assertThat(prisonCode).isEqualTo(prison.code)
      assertThat(arrivedAt).isEqualTo(arrivalTime)
      assertThat(departedAt).isNull()
      assertThat(status).isEqualTo(PrisonStay.Status.RESIDENT)
    }

    val episodes = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier)
    assertThat(episodes).hasSize(1)
    with(episodes.single()) {
      assertThat(commencedAt).isEqualTo(arrivalTime)
      assertThat(concludedAt).isNull()
      assertThat(status).isEqualTo(CustodialEpisode.Status.ACTIVE)
    }
  }

  @Test
  fun `reorders out of order arrival before earlier sequence MRG release on same day`() {
    val personIdentifier = personIdentifier()
    val prison = prison()
    val bookingId = newId()

    val initialArrivalTime = LocalDateTime.of(2026, 11, 18, 18, 30)
    val outOfOrderArrivalTime = LocalDateTime.of(2026, 11, 18, 19, 0)
    val mrgReleaseTime = LocalDateTime.of(2026, 11, 18, 19, 1)

    val series = givenSeries(
      custodialSeries(
        personIdentifier,
        openedAt = initialArrivalTime,
        legacyId = bookingId,
      ),
    )

    givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("N", "Unconvicted Remand"),
        destination = prison,
        occurredAt = initialArrivalTime,
        legacyId = "${bookingId}_1",
      ),
    )
    givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("L", "Licence Revokee"),
        destination = prison,
        occurredAt = outOfOrderArrivalTime,
        legacyId = "${bookingId}_3",
      ),
    )
    givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("MRG", "Administrative Release due to Merge"),
        origin = prison,
        destination = SimpleLocation("OUTSIDE"),
        occurredAt = mrgReleaseTime,
        legacyId = "${bookingId}_2",
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(1)
    with(stays.single()) {
      assertThat(prisonCode).isEqualTo(prison.code)
      assertThat(arrivedAt).isEqualTo(initialArrivalTime)
      assertThat(departedAt).isNull()
      assertThat(status).isEqualTo(PrisonStay.Status.RESIDENT)
    }

    val episodes = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier)
    assertThat(episodes).hasSize(1)
    with(episodes.single()) {
      assertThat(commencedAt).isEqualTo(initialArrivalTime)
      assertThat(concludedAt).isNull()
      assertThat(status).isEqualTo(CustodialEpisode.Status.ACTIVE)
    }
  }

  @Test
  fun `handles out of order arrival and bailed release on same day and booking`() {
    val personIdentifier = personIdentifier()
    val prison = prison()
    val bookingId = newId()

    val admissionTime = LocalDateTime.of(2010, 9, 3, 18, 30)
    val courtDepTime = LocalDateTime.of(2010, 9, 7, 8, 30)
    val sameDayArrivalTime = LocalDateTime.of(2010, 9, 10, 18, 30)
    val sameDayBailReleaseTime = LocalDateTime.of(2010, 9, 10, 18, 30)

    val series = givenSeries(
      custodialSeries(
        personIdentifier,
        openedAt = admissionTime,
        legacyId = bookingId,
      ),
    )

    val initialArrival = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("N", "Unconvicted Remand"),
        destination = prison,
        occurredAt = admissionTime,
        legacyId = "${bookingId}_4",
      ),
    )
    givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.COURT_APPEARANCE,
        reason = CodedReason("DC", "Discharged to Court"),
        origin = prison,
        occurredAt = courtDepTime,
        legacyId = "${bookingId}_5",
      ),
    )
    val newAdmission = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.ARRIVAL,
        journeyType = ExternalJourney.Type.ADMISSION,
        reason = CodedReason("I", "Imprisonment Without Option"),
        destination = prison,
        occurredAt = sameDayArrivalTime,
        legacyId = "${bookingId}_7",
      ),
    )
    val initialRel = givenMovement(
      externalMovement(
        series,
        movementType = ExternalMovement.Type.DEPARTURE,
        journeyType = ExternalJourney.Type.RELEASE,
        reason = CodedReason("BL", "Bailed"),
        origin = prison,
        destination = SimpleLocation("OUTSIDE"),
        occurredAt = sameDayBailReleaseTime,
        legacyId = "${bookingId}_6",
      ),
    )

    refresh.execute(RefreshPersonMovementIntervals(personIdentifier))

    val stays = stayRepository.findAllByPersonIdentifierOrderByArrivedAtAsc(personIdentifier)
    assertThat(stays).hasSize(2)
    with(stays.first()) {
      assertThat(prisonCode).isEqualTo(prison.code)
      assertThat(arrivedAt).isEqualTo(initialArrival.occurredAt)
      assertThat(departedAt).isEqualTo(initialRel.occurredAt)
      assertThat(status).isEqualTo(PrisonStay.Status.RELEASED)
    }
    with(stays.last()) {
      assertThat(prisonCode).isEqualTo(prison.code)
      assertThat(arrivedAt).isEqualTo(newAdmission.occurredAt)
      assertThat(departedAt).isNull()
      assertThat(status).isEqualTo(PrisonStay.Status.RESIDENT)
    }

    val episodes = episodeRepository.findAllByPersonIdentifierOrderByCommencedAtDesc(personIdentifier).reversed()
    assertThat(episodes).hasSize(2)
    with(episodes.first()) {
      assertThat(commencedAt).isEqualTo(initialArrival.occurredAt)
      assertThat(concludedAt).isEqualTo(initialRel.occurredAt)
      assertThat(status).isEqualTo(CustodialEpisode.Status.COMPLETED)
    }
    with(episodes.last()) {
      assertThat(commencedAt).isEqualTo(newAdmission.occurredAt)
      assertThat(concludedAt).isNull()
      assertThat(status).isEqualTo(CustodialEpisode.Status.ACTIVE)
    }
  }
}
