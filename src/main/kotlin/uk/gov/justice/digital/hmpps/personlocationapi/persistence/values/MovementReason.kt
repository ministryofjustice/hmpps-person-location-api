package uk.gov.justice.digital.hmpps.personlocationapi.persistence.values

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo
import io.swagger.v3.oas.annotations.media.DiscriminatorMapping
import io.swagger.v3.oas.annotations.media.Schema

const val REASON_TYPE = "reasonType"
const val CODED_REASON = "CodedReason"
const val HIERARCHICAL_REASON = "HierarchicalReason"

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = REASON_TYPE)
@JsonSubTypes(
  JsonSubTypes.Type(value = CodedReason::class, name = CODED_REASON),
  JsonSubTypes.Type(value = HierarchicalReason::class, name = HIERARCHICAL_REASON),
)
@Schema(
  description = "Represents a movement reason",
  discriminatorProperty = REASON_TYPE,
  discriminatorMapping = [
    DiscriminatorMapping(value = CODED_REASON, schema = CodedReason::class),
    DiscriminatorMapping(value = HIERARCHICAL_REASON, schema = HierarchicalReason::class),
  ],
  subTypes = [CodedReason::class, HierarchicalReason::class],
)
sealed interface MovementReason {
  val description: String
}

@Schema(description = "Standard reference data code and description", name = CODED_REASON)
data class CodedReason(val code: String, override val description: String) : MovementReason {
  @JsonIgnore
  fun isAbscondedOrEscaped(): Boolean = code in ABSCONDED_CODES

  @JsonIgnore
  fun isDeceased(): Boolean = code == DECEASED

  @JsonIgnore
  fun isMergeReason(): Boolean = code == MERGED

  companion object {
    private const val DECEASED = "DEC"
    private const val UNLAWFULLY_AT_LARGE = "UAL"
    private const val ESCAPED = "ESC"
    private const val ABSCOND_END_OF_LICENCE = "UAL_ECL"
    private const val MERGED = "MRG"
    private val ABSCONDED_CODES = listOf(UNLAWFULLY_AT_LARGE, ESCAPED, ABSCOND_END_OF_LICENCE)
  }
}

@Schema(description = "More complex hierarchies of reference data such as TAP", name = HIERARCHICAL_REASON)
data class HierarchicalReason(
  val hierarchy: List<CodedReason>,
) : MovementReason {
  override val description: String = hierarchy.joinToString(" > ") { it.description }
}
