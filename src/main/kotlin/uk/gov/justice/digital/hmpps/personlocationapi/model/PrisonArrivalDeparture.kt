package uk.gov.justice.digital.hmpps.personlocationapi.model

import java.time.LocalDateTime

data class PrisonArrival(val personIdentifier: String, val type: ArrivalType, val arrivedAt: LocalDateTime)
data class PrisonArrivals(val arrivals: List<PrisonArrival>)

data class PrisonDeparture(val personIdentifier: String, val type: DepartureType, val departedAt: LocalDateTime)
data class PrisonDepartures(val departures: List<PrisonDeparture>)
