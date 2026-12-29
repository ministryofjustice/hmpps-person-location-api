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
import org.springframework.web.bind.annotation.RestController
import uk.gov.justice.digital.hmpps.personlocationapi.access.Roles
import uk.gov.justice.digital.hmpps.personlocationapi.config.OpenApiTags.INTEGRATIONS
import uk.gov.justice.digital.hmpps.personlocationapi.model.PersonLocationStatus
import uk.gov.justice.digital.hmpps.personlocationapi.service.RetrieveLocationStatus
import uk.gov.justice.hmpps.kotlin.common.ErrorResponse

@Tag(name = INTEGRATIONS)
@RestController
@RequestMapping("/integrations/people/{personIdentifier}")
@PreAuthorize("hasRole('${Roles.PERSON_LOCATION_STATUS_RO}')")
class PersonController(private val locationStatus: RetrieveLocationStatus) {
  @Operation(summary = "Retrieve the current movement-related status and location of a person.")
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
        description = "The current state and location of a person.",
        content = [Content(schema = Schema(implementation = PersonLocationStatus::class))],
      ),
    ],
  )
  @GetMapping("/location-status")
  fun getCurrentLocationStatus(@PathVariable personIdentifier: String): PersonLocationStatus = locationStatus.forPerson(personIdentifier)
}
