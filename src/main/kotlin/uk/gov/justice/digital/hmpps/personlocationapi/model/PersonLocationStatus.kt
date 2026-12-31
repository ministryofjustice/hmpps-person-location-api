package uk.gov.justice.digital.hmpps.personlocationapi.model

import java.time.LocalDateTime

data class PersonLocationStatus(
  val inCustody: Boolean,
  val isUnlawfullyAtLarge: Boolean,
  val temporarilyAbsent: Boolean,
  val responsiblePrison: PersonLocationPrison?,
)

data class PersonLocationPrison(val code: String, val arrivedAt: LocalDateTime)
