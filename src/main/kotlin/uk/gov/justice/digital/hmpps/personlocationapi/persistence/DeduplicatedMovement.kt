package uk.gov.justice.digital.hmpps.personlocationapi.persistence

import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.CustodialEpisode
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.ExternalJourney
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.ExternalMovement
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.PrisonStay
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.values.CodedReason
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.values.Court
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.values.HierarchicalReason
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.values.Hospital
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.values.Location
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.values.MovementReason
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.values.Prison
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.values.SimpleLocation
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.values.externalreference.ExternalReference
import java.time.LocalDateTime

data class DeduplicatedMovement(
  val occurredAt: LocalDateTime,
  val movementType: ExternalMovement.Type,
  val journeyType: ExternalJourney.Type,
  val origin: Location?,
  val destination: Location?,
  val reason: MovementReason,
  val externalReference: ExternalReference?,
  val legacyIds: Set<BookingIdSequence>,
)

data class BookingIdSequence(val bookingId: Long, val sequence: Int)

private fun Location?.priority(): Int = when (this) {
  is Prison -> 1
  is Court -> 2
  is Hospital -> 3
  is SimpleLocation -> 4
  null -> 5
}

internal fun List<ExternalMovement>.deduplicateAndPrioritize(): List<DeduplicatedMovement> = this.groupBy { it.occurredAt to it.movementType }
  .map { (key, duplicates) ->
    DeduplicatedMovement(
      occurredAt = key.first,
      movementType = key.second,
      journeyType = duplicates.maxBy { it.journeyType.ordinal }.journeyType,
      origin = duplicates.map { it.origin }.minByOrNull { it.priority() },
      destination = duplicates.map { it.destination }.minByOrNull { it.priority() },
      reason = duplicates.map { it.reason }.distinct()
        .let { if (it.size > 1) HierarchicalReason(it.filterIsInstance<CodedReason>()) else it.single() },
      externalReference = duplicates.firstOrNull { it.scheduleReference != null }?.scheduleReference,
      legacyIds = duplicates.mapNotNull { d -> d.legacyIds?.let { BookingIdSequence(it.first, it.second) } }.toSet(),
    )
  }.sortedWith(compareBy({ it.occurredAt }, { it.movementType != ExternalMovement.Type.ARRIVAL }))

internal fun List<DeduplicatedMovement>.projectIntervals(effectiveRefreshFrom: LocalDateTime?): List<TargetInterval> = mapIndexedNotNull { idx, current ->
  val next = getOrNull(idx + 1)

  if (effectiveRefreshFrom != null && current.occurredAt.isBefore(effectiveRefreshFrom)) {
    return@mapIndexedNotNull null
  }
  if (next != null && !next.occurredAt.isAfter(current.occurredAt)) {
    return@mapIndexedNotNull null
  }

  TargetInterval(
    validFrom = current.occurredAt,
    validTo = next?.occurredAt,
    movementType = current.movementType,
    origin = requireNotNull(current.origin),
    destination = current.destination,
    journeyType = current.journeyType,
    reason = current.reason,
  )
}

internal fun List<DeduplicatedMovement>.hasStrictAlternation(): Boolean {
  if (size <= 1) return true
  return zipWithNext().all { (first, second) -> first.movementType != second.movementType }
}

private fun DeduplicatedMovement.sharedBookingSequences(
  other: DeduplicatedMovement,
): List<Pair<BookingIdSequence, BookingIdSequence>> = legacyIds.flatMap { these ->
  other.legacyIds
    .filter { others -> others.bookingId == these.bookingId }
    .map { others -> these to others }
}

internal fun List<DeduplicatedMovement>.normalizeForTimeline(): List<DeduplicatedMovement> {
  val sorted = sortedWith(
    compareBy<DeduplicatedMovement> { it.occurredAt }
      .thenBy { movement -> movement.legacyIds.minOfOrNull { it.sequence } ?: 0 },
  )
  if (sorted.hasStrictAlternation()) {
    return sorted
  }

  val normalized = mutableListOf<DeduplicatedMovement>()
  var activePrisonCode: String? = null
  var sawArrivalAtDifferentPrisonSinceDeparture = false

  for (movement in sorted) {
    when (movement.movementType) {
      ExternalMovement.Type.ARRIVAL -> {
        val arrivalPrison = (movement.destination as? Prison)?.code
        val previous = normalized.lastOrNull()

        if (previous?.movementType == ExternalMovement.Type.ARRIVAL) {
          val previousPrison = (previous.destination as? Prison)?.code
          if (arrivalPrison != null && arrivalPrison == previousPrison) {
            normalized[normalized.lastIndex] = previous.mergeWith(movement)
            activePrisonCode = arrivalPrison
            sawArrivalAtDifferentPrisonSinceDeparture = false
            continue
          }
        }

        if (arrivalPrison != null && arrivalPrison == activePrisonCode) {
          val openArrivalIndex = normalized.indexOfLast {
            it.movementType == ExternalMovement.Type.ARRIVAL &&
              (it.destination as? Prison)?.code == arrivalPrison
          }
          val hasDepartureAfterOpenArrival = openArrivalIndex >= 0 &&
            (openArrivalIndex + 1 until normalized.size).any {
              normalized[it].movementType == ExternalMovement.Type.DEPARTURE
            }

          if (openArrivalIndex >= 0 && !hasDepartureAfterOpenArrival) {
            normalized[openArrivalIndex] = normalized[openArrivalIndex].mergeWith(movement)
            sawArrivalAtDifferentPrisonSinceDeparture = false
            continue
          }
        }

        if (arrivalPrison != null && activePrisonCode != null && arrivalPrison != activePrisonCode) {
          sawArrivalAtDifferentPrisonSinceDeparture = true
        }

        activePrisonCode = arrivalPrison
        normalized += movement
      }

      ExternalMovement.Type.DEPARTURE -> {
        val departurePrison = (movement.origin as? Prison)?.code
        val lastDepartureIndex = normalized.indexOfLast {
          it.movementType == ExternalMovement.Type.DEPARTURE &&
            (it.origin as? Prison)?.code == departurePrison
        }

        if (
          departurePrison != null &&
          lastDepartureIndex >= 0 &&
          !sawArrivalAtDifferentPrisonSinceDeparture
        ) {
          val earlierDeparture = normalized[lastDepartureIndex]
          val hasArrivalBetween = (lastDepartureIndex + 1 until normalized.size).any { idx ->
            normalized[idx].movementType == ExternalMovement.Type.ARRIVAL
          }

          val keepBothForUalThenRelease =
            earlierDeparture.reason.isUal() && !movement.reason.isUal()

          val canCollapseReleases =
            !hasArrivalBetween &&
              !keepBothForUalThenRelease &&
              earlierDeparture.journeyType == ExternalJourney.Type.RELEASE &&
              movement.journeyType == ExternalJourney.Type.RELEASE &&
              earlierDeparture.occurredAt.toLocalDate() == movement.occurredAt.toLocalDate()

          if (canCollapseReleases) {
            normalized[lastDepartureIndex] = movement.mergeWith(earlierDeparture)
            if (departurePrison == activePrisonCode) {
              activePrisonCode = null
            }
            continue
          }
        }

        val hasPrecedingArrival = normalized.any { it.movementType == ExternalMovement.Type.ARRIVAL }
        if (!hasPrecedingArrival) {
          normalized += movement
          continue
        }

        if (departurePrison != null && departurePrison == activePrisonCode) {
          activePrisonCode = null
        }
        sawArrivalAtDifferentPrisonSinceDeparture = false
        normalized += movement
      }
    }
  }

  val reordered = normalized.toMutableList()
  for (i in 0 until reordered.size - 1) {
    val first = reordered[i]
    val second = reordered[i + 1]

    val sharedPairs = first.sharedBookingSequences(second)
    val isOutOfOrderArrivalBeforeEarlierSeqRelease =
      first.movementType == ExternalMovement.Type.ARRIVAL &&
        second.movementType == ExternalMovement.Type.DEPARTURE &&
        second.journeyType == ExternalJourney.Type.RELEASE &&
        first.occurredAt.toLocalDate() == second.occurredAt.toLocalDate() &&
        sharedPairs.any { (arrivalSeq, releaseSeq) -> releaseSeq.sequence < arrivalSeq.sequence }

    if (isOutOfOrderArrivalBeforeEarlierSeqRelease) {
      reordered[i] = second
      reordered[i + 1] = first
      continue
    }

    val isReleaseThenTrailingArrival =
      first.movementType == ExternalMovement.Type.DEPARTURE &&
        first.journeyType == ExternalJourney.Type.RELEASE &&
        !first.reason.isForMerge() &&
        first.origin is Prison &&
        second.movementType == ExternalMovement.Type.ARRIVAL &&
        i + 1 == reordered.lastIndex &&
        first.occurredAt.toLocalDate() == second.occurredAt.toLocalDate() &&
        first.legacyIds.any { these -> second.legacyIds.any { others -> others.bookingId == these.bookingId } } &&
        reordered.subList(0, i).any { earlier ->
          earlier.movementType == ExternalMovement.Type.DEPARTURE &&
            earlier.journeyType == ExternalJourney.Type.RELEASE &&
            earlier.legacyIds.any { these -> first.legacyIds.any { others -> others.bookingId == these.bookingId } }
        }

    if (isReleaseThenTrailingArrival) {
      reordered[i] = second.copy(occurredAt = first.occurredAt)
      reordered[i + 1] = first.copy(occurredAt = second.occurredAt)
    }
  }

  return reordered
}

private fun MovementReason.isUal(): Boolean = this is CodedReason && isAbscondedOrEscaped()

private fun DeduplicatedMovement.mergeWith(other: DeduplicatedMovement): DeduplicatedMovement = copy(
  journeyType = maxOf(journeyType, other.journeyType, compareBy { it.ordinal }),
  destination = destination ?: other.destination,
  origin = origin ?: other.origin,
  externalReference = externalReference ?: other.externalReference,
  legacyIds = legacyIds + other.legacyIds,
)

internal fun List<DeduplicatedMovement>.projectTimeline(): ProjectedTimeline {
  val episodes = mutableListOf<TargetEpisode>()
  val stays = mutableListOf<TargetStay>()
  val journeys = mutableListOf<TargetJourney>()

  var currentEpisode: TargetEpisode? = null
  var currentStay: TargetStay? = null
  var currentJourney: TargetJourney? = null
  val openBookings = mutableSetOf<Long>()

  for (index in indices) {
    val movement = this[index]
    val (occurredAt, movementType, journeyType, origin, destination, reason, externalReference, legacyIds) = movement
    val legacyBookingIds = legacyIds.map { it.bookingId }.toSet()

    when (movementType) {
      ExternalMovement.Type.DEPARTURE -> {
        if (journeyType == ExternalJourney.Type.RELEASE && (origin is Prison || currentStay != null || currentEpisode != null)) {
          val hadOtherOpenBooking = (openBookings - legacyBookingIds).isNotEmpty()
          openBookings.removeAll(legacyBookingIds)

          val episodeStart = currentEpisode?.commencedAt
          val remainingEpisodeMovements = subList(index + 1, size).filter { next ->
            episodeStart == null || !next.occurredAt.isBefore(episodeStart)
          }
          val activeRemainingMovements = if (!reason.isForMerge()) {
            remainingEpisodeMovements.filterNot { next ->
              next.movementType == ExternalMovement.Type.DEPARTURE &&
                next.journeyType == ExternalJourney.Type.RELEASE &&
                next.reason.isForMerge()
            }
          } else {
            remainingEpisodeMovements
          }
          val remainingBookingIds =
            activeRemainingMovements.flatMapTo(mutableSetOf()) { m -> m.legacyIds.map { it.bookingId } }
          openBookings.retainAll(remainingBookingIds)

          val hasOtherOpenBooking = openBookings.isNotEmpty()
          val episodeBookingIds = currentEpisode?.let { ep ->
            subList(0, index)
              .filter { !it.occurredAt.isBefore(ep.commencedAt) }
              .flatMapTo(mutableSetOf()) { m -> m.legacyIds.map { it.bookingId } }
          }.orEmpty()

          val shouldCloseCustody = when {
            hasOtherOpenBooking -> false

            reason.isForMerge() -> {
              !hadOtherOpenBooking &&
                index == lastIndex &&
                legacyBookingIds.isNotEmpty() &&
                currentEpisode != null &&
                (
                  (currentStay != null && currentStay.legacyBookingIds.containsAll(legacyBookingIds)) ||
                    episodeBookingIds.containsAll(legacyBookingIds)
                  )
            }

            else -> true
          }

          if (shouldCloseCustody) {
            currentStay?.apply {
              departedAt = occurredAt
              status = PrisonStay.Status.RELEASED
              if (arrivedAt.isEqual(departedAt)) {
                stays.remove(this)
              }
            }
            currentStay = null

            currentJourney?.apply {
              concludedAt = occurredAt
              if (commencedAt.isEqual(concludedAt)) {
                journeys.remove(this)
              }
            }
            currentJourney = null

            currentEpisode?.apply {
              if (reason is CodedReason && reason.isAbscondedOrEscaped()) {
                status = CustodialEpisode.Status.UNLAWFULLY_AT_LARGE
              } else {
                concludedAt = occurredAt
                status = if (reason is CodedReason && reason.isDeceased()) {
                  CustodialEpisode.Status.DECEASED
                } else {
                  CustodialEpisode.Status.COMPLETED
                }
                if (commencedAt.isEqual(concludedAt)) {
                  episodes.remove(this)
                }
                currentEpisode = null
                openBookings.clear()
              }
            }
          }
        } else if (origin is Prison) {
          if (currentEpisode != null) {
            openBookings.addAll(legacyBookingIds)
          }

          if (currentJourney == null && (destination !is Prison || destination.isRealPrison())) {
            currentJourney = TargetJourney(
              commencedAt = occurredAt,
              journeyType = journeyType,
              origin = origin,
              destination = destination,
              externalReference = externalReference,
            ).also { journeys.add(it) }
          }
          currentStay?.apply {
            if (journeyType == ExternalJourney.Type.TRANSFER) {
              departedAt = occurredAt
              status = PrisonStay.Status.TRANSFERRED_OUT
              if (arrivedAt.isEqual(departedAt)) {
                stays.remove(this)
              }
              currentStay = null
            } else {
              status = PrisonStay.Status.IN_TRANSIT_EXTERNAL
            }
          }
          currentEpisode?.status = CustodialEpisode.Status.TEMPORARY_ABSENCE
        }
      }

      ExternalMovement.Type.ARRIVAL -> {
        currentStay?.apply {
          if (destination is Prison && destination.code == prisonCode) {
            departedAt = null
            status = PrisonStay.Status.RESIDENT
            this.legacyBookingIds.addAll(legacyBookingIds)
          }
        }
        currentJourney?.apply {
          this.concludedAt = occurredAt
          this.destination = destination ?: this.destination
          if (commencedAt.isEqual(concludedAt)) {
            journeys.remove(this)
          }
        }
        currentJourney = null

        if (destination is Prison) {
          val canStartEpisode = currentEpisode == null &&
            destination.isRealPrison() &&
            journeyType !in setOf(
              ExternalJourney.Type.TEMPORARY_ABSENCE,
              ExternalJourney.Type.COURT_APPEARANCE,
            )

          if (canStartEpisode) {
            openBookings.clear()
            currentEpisode = TargetEpisode(commencedAt = occurredAt).also { episodes.add(it) }
          } else {
            currentEpisode?.status = CustodialEpisode.Status.ACTIVE
          }

          if (currentEpisode != null) {
            openBookings.addAll(legacyBookingIds)
          }

          if (currentEpisode != null && (currentStay == null || currentStay.prisonCode != destination.code)) {
            currentStay?.apply {
              departedAt = occurredAt
              status = PrisonStay.Status.TRANSFERRED_OUT
              if (arrivedAt.isEqual(departedAt)) {
                stays.remove(this)
              }
            }
            if (destination.isRealPrison()) {
              currentStay = TargetStay(
                arrivedAt = occurredAt,
                prisonCode = destination.code,
                legacyBookingIds = legacyBookingIds.toMutableSet(),
              ).also { stays.add(it) }
            }
          }
        }
      }
    }
  }

  return ProjectedTimeline(episodes, stays, journeys)
}

private fun MovementReason.isForMerge() = (this is CodedReason && isMergeReason())
