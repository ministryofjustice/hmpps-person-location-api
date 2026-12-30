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
import uk.gov.justice.digital.hmpps.personlocationapi.model.PrisonArrivals
import uk.gov.justice.digital.hmpps.personlocationapi.service.RetrieveArrivals
import uk.gov.justice.hmpps.kotlin.common.ErrorResponse
import java.time.LocalDate

@Tag(name = INTEGRATIONS)
@RestController
@RequestMapping("/integrations/prisons/{prisonCode}")
@PreAuthorize("hasRole('${Roles.PRISON_ARRIVALS_RO}')")
class PrisonController(private val retrieveArrivals: RetrieveArrivals) {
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
  fun getArrivalsFor(@PathVariable prisonCode: String, @RequestParam date: LocalDate?): PrisonArrivals = retrieveArrivals.retrieveFor(prisonCode, date ?: LocalDate.now())
}
