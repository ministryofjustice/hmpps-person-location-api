package uk.gov.justice.digital.hmpps.personlocationapi.model

import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.Arrival
import uk.gov.justice.digital.hmpps.personlocationapi.persistence.entities.Departure
import java.time.LocalDateTime

data class PrisonArrival(val personIdentifier: String, val type: ArrivalType, val arrivedAt: LocalDateTime)
data class PrisonArrivals(val arrivals: List<PrisonArrival>)
fun Arrival.asPrisonArrival() = PrisonArrival(personIdentifier, ArrivalType.valueOf(category), arrivedAt)

data class PrisonDeparture(val personIdentifier: String, val type: DepartureType, val departedAt: LocalDateTime)
data class PrisonDepartures(val departures: List<PrisonDeparture>)
fun Departure.asPrisonDeparture() = PrisonDeparture(personIdentifier, DepartureType.valueOf(category), departedAt)
