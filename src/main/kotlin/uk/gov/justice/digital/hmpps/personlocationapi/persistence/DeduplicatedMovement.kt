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
import java.lang.classfile.Attributes.code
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
  is SimpleLocation if (description == "UNKNOWN" || description == "OUTSIDE") -> 5
  is SimpleLocation -> 4
  null -> 6
}

private fun MovementReason.priority(): Int = when {
  this is HierarchicalReason -> 0
  this is CodedReason && code == "NOTR" -> 2
  this is CodedReason && code == "R" -> 3
  else -> 1
}

internal fun List<DeduplicatedMovement>.orderForTimeline(): List<DeduplicatedMovement> {
  val ordered = toMutableList()
  for (i in 0 until ordered.lastIndex) {
    val current = ordered[i]
    val next = ordered[i + 1]
    if (current.isOutOfSequenceWithinSameBooking(next)) {
      ordered[i] = next.copy(occurredAt = minOf(current.occurredAt, next.occurredAt))
      ordered[i + 1] = current.copy(occurredAt = maxOf(current.occurredAt, next.occurredAt))
    }
  }
  return ordered
}

private fun DeduplicatedMovement.isOutOfSequenceWithinSameBooking(next: DeduplicatedMovement): Boolean {
  val sharedBookings = sharedBookingSequences(next)
  if (sharedBookings.isEmpty()) return false
  if (occurredAt.toLocalDate() != next.occurredAt.toLocalDate()) return false
  return sharedBookings.any { (currentSeq, nextSeq) -> nextSeq.sequence < currentSeq.sequence }
}

internal fun List<ExternalMovement>.deduplicateAndPrioritize(): List<DeduplicatedMovement> = groupBy { it.occurredAt to it.movementType }
  .map { (key, duplicates) ->
    DeduplicatedMovement(
      occurredAt = key.first,
      movementType = key.second,
      journeyType = duplicates.maxBy { it.journeyType.ordinal }.journeyType,
      origin = duplicates.map { it.origin }.minByOrNull { it.priority() },
      destination = duplicates.map { it.destination }.minByOrNull { it.priority() },
      reason = duplicates.map { it.reason }.distinct().minBy { it.priority() },
      externalReference = duplicates.firstOrNull { it.scheduleReference != null }?.scheduleReference,
      legacyIds = duplicates.mapNotNull { d -> d.legacyIds?.let { BookingIdSequence(it.first, it.second) } }.toSet(),
    )
  }

internal fun List<DeduplicatedMovement>.projectIntervals(
  effectiveRefreshFrom: LocalDateTime?,
): List<TargetInterval> {
  val rawIntervals = mapIndexedNotNull { idx, (val occurredAt, val movementType, val journeyType, val origin, val destination, val reason) ->
    if (effectiveRefreshFrom != null && occurredAt.isBefore(effectiveRefreshFrom)) {
      return@mapIndexedNotNull null
    }

    val nextValidTo = subList(idx + 1, size)
      .firstOrNull { it.occurredAt.isAfter(occurredAt) }
      ?.occurredAt

    if (nextValidTo != null && !nextValidTo.isAfter(occurredAt)) {
      return@mapIndexedNotNull null
    }

    TargetInterval(
      validFrom = occurredAt,
      validTo = nextValidTo,
      movementType = movementType,
      origin = requireNotNull(origin),
      destination = destination,
      journeyType = journeyType,
      reason = reason,
    )
  }

  return rawIntervals.sanitiseNonOverlapping()
}

internal fun List<TargetInterval>.sanitiseNonOverlapping(): List<TargetInterval> {
  if (isEmpty()) return emptyList()

  val sorted = sortedBy { it.validFrom }.toMutableList()
  val result = mutableListOf<TargetInterval>()

  for (i in sorted.indices) {
    val current = sorted[i]
    val next = sorted.getOrNull(i + 1)

    val boundedTo = when {
      next == null -> current.validTo
      current.validTo == null -> next.validFrom
      current.validTo.isAfter(next.validFrom) -> next.validFrom
      else -> current.validTo
    }

    if (boundedTo != null && !boundedTo.isAfter(current.validFrom)) {
      continue
    }

    result += current.copy(validTo = boundedTo)
  }

  return result
}

private fun DeduplicatedMovement.sharedBookingSequences(other: DeduplicatedMovement): List<Pair<BookingIdSequence, BookingIdSequence>> {
  val these = legacyIds.groupBy({ it.bookingId }, { it.sequence })
  val those = other.legacyIds.groupBy({ it.bookingId }, { it.sequence })
  val bookingIds = these.keys intersect those.keys
  return bookingIds.map { bid ->
    Pair(BookingIdSequence(bid, these[bid]!!.min()), BookingIdSequence(bid, those[bid]!!.min()))
  }
}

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
              (!hadOtherOpenBooking || origin?.isRealPrison() == false) &&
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
