package uk.gov.justice.digital.hmpps.personlocationapi.controller

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import uk.gov.justice.digital.hmpps.personlocationapi.access.Roles
import uk.gov.justice.digital.hmpps.personlocationapi.config.OpenApiTags.INTEGRATIONS
import uk.gov.justice.digital.hmpps.personlocationapi.model.ArrivalDepartureCounts
import uk.gov.justice.digital.hmpps.personlocationapi.model.PrisonArrivals
import uk.gov.justice.digital.hmpps.personlocationapi.model.PrisonDepartures
import uk.gov.justice.digital.hmpps.personlocationapi.service.RetrieveArrivalsAndDepartures
import uk.gov.justice.hmpps.kotlin.common.ErrorResponse
import java.time.LocalDate

@Tag(name = INTEGRATIONS)
@RestController
@RequestMapping("/integrations/prisons/{prisonCode}")
class PrisonController(private val retrieve: RetrieveArrivalsAndDepartures) {
  @Operation(summary = "Retrieves arrivals for a given prison for a given day.")
  @ApiResponses(
    value = [
      ApiResponse(
        responseCode = "401",
        description = "Unauthorised, requires a valid Oauth2 token.",
        content = [Content(schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "403",
        description = "Forbidden, requires an appropriate role.",
        content = [Content(schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "200",
        description = "An object representing the people who have arrived for a given day",
        content = [Content(schema = Schema(implementation = PrisonArrivals::class))],
      ),
    ],
  )
  @GetMapping("/arrivals")
  @PreAuthorize("hasRole('${Roles.PRISON_ARRIVALS_RO}')")
  fun getArrivalsFor(@PathVariable prisonCode: String, @RequestParam date: LocalDate?): PrisonArrivals = retrieve.arrivals(prisonCode, date ?: LocalDate.now())

  @Operation(summary = "Retrieves departures for a given prison for a given day.")
  @ApiResponses(
    value = [
      ApiResponse(
        responseCode = "401",
        description = "Unauthorised, requires a valid Oauth2 token.",
        content = [Content(schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "403",
        description = "Forbidden, requires an appropriate role.",
        content = [Content(schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "200",
        description = "An object representing the people who have departed for a given day",
        content = [Content(schema = Schema(implementation = PrisonDepartures::class))],
      ),
    ],
  )
  @GetMapping("/departures")
  @PreAuthorize("hasRole('${Roles.PRISON_DEPARTURES_RO}')")
  fun getDeparturesFor(@PathVariable prisonCode: String, @RequestParam date: LocalDate?): PrisonDepartures = retrieve.departures(prisonCode, date ?: LocalDate.now())

  @Operation(summary = "Retrieves count of arrivals and departures and those en-route at the time of the call.")
  @ApiResponses(
    value = [
      ApiResponse(
        responseCode = "401",
        description = "Unauthorised, requires a valid Oauth2 token.",
        content = [Content(schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "403",
        description = "Forbidden, requires an appropriate role.",
        content = [Content(schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "200",
        description = "The counts of arrivals, departures and those en-route.",
        content = [Content(schema = Schema(implementation = ArrivalDepartureCounts::class))],
      ),
    ],
  )
  @GetMapping("/arrival-departure-counts")
  @PreAuthorize("hasAnyRole('${Roles.PRISON_ARRIVALS_RO}', '${Roles.PRISON_DEPARTURES_RO}')")
  fun getCurrentCounts(@PathVariable prisonCode: String): ArrivalDepartureCounts = retrieve.currentCounts(prisonCode)
}
