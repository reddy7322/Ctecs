package com.example.globalchainage

import com.example.model.Chainage
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import java.util.Locale
import kotlin.math.abs

/**
 * Isolated data models for the independent Global Chainage Correction & KMZ Converter tool.
 * Completely independent from existing KMZ/KML Management and Local Chainage Calibration models.
 */

enum class GlobalGeometryType(val label: String) {
    POINT("Point"),
    LINE_STRING("LineString"),
    POLYGON("Polygon"),
    MULTI_POLYGON("MultiPolygon"),
    MULTI_GEOMETRY("MultiGeometry")
}

enum class CarriagewayClass(val label: String) {
    CENTRELINE("Centreline"),
    MAIN("Main Carriageway"),
    LHS("LHS Carriageway"),
    RHS("RHS Carriageway"),
    BOUNDARY("Road Boundary"),
    SERVICE_ROAD("Service / Slip Road"),
    OTHER("Other Geometry")
}

enum class AlignmentDirection(val label: String) {
    INCREASING("Increasing Chainage"),
    DECREASING("Decreasing Chainage"),
    UNKNOWN("Direction Unverified")
}

enum class CentrelineSourceType(val label: String) {
    EXISTING_CENTRELINE("Existing Centreline Detected"),
    GENERATED_FROM_LHS_RHS("Generated from LHS & RHS Carriageways"),
    GENERATED_FROM_BOUNDARIES("Generated from Road Boundaries"),
    GENERATED_FROM_POLYGONS("Generated from Corridor Polygons"),
    MARKER_GUIDED("Guided by Chainage Markers"),
    PRIMARY_ALIGNMENT("Primary Road Alignment"),
    MANUAL_SELECTION("Manually Selected / Adjusted")
}

data class ImportedGeometryItem(
    val id: String,
    val name: String,
    val description: String = "",
    val folderPath: List<String> = emptyList(),
    val geometryType: GlobalGeometryType,
    val carriagewayClass: CarriagewayClass,
    val point: GeoPoint? = null,
    val linePaths: List<List<GeoPoint>> = emptyList(),
    val polygonRings: List<List<GeoPoint>> = emptyList(),
    val lengthMetres: Double = 0.0,
    val parsedChainage: Chainage? = null,
    val extendedData: Map<String, String> = emptyMap()
) {
    val folderDisplay: String
        get() = if (folderPath.isEmpty()) "Root" else folderPath.joinToString(" / ")

    val primaryPolyline: List<GeoPoint>
        get() = linePaths.maxByOrNull { it.size }
            ?: polygonRings.maxByOrNull { it.size }
            ?: emptyList()
}

data class ChainagePlacemark(
    val id: String,
    val originalLabel: String,
    val originalChainage: Chainage,
    val point: GeoPoint,
    val folderPath: List<String> = emptyList(),
    val description: String = "",
    val carriagewayClass: CarriagewayClass = CarriagewayClass.CENTRELINE,
    val extendedData: Map<String, String> = emptyMap()
)

data class ImportedAlignmentPackage(
    val id: String,
    val fileName: String,
    val baseName: String,
    val isKmz: Boolean,
    val fileSizeBytes: Long,
    val originalBytes: ByteArray,
    val primaryKmlEntryName: String,
    val originalKmlXml: String,
    val embeddedAssets: Map<String, ByteArray> = emptyMap(),
    val documentName: String,
    val folderPaths: List<String>,
    val geometries: List<ImportedGeometryItem>,
    val chainagePlacemarks: List<ChainagePlacemark>,
    val existingStartChainage: Chainage?,
    val existingEndChainage: Chainage?,
    val estimatedLengthMetres: Double,
    val hasExistingCentreline: Boolean,
    val hasLhsCarriageway: Boolean,
    val hasRhsCarriageway: Boolean,
    val hasPolygons: Boolean,
    val hasMultiGeometry: Boolean,
    val coordinateSystem: String,
    val alignmentDirection: AlignmentDirection,
    val bounds: GeoBounds,
    val alreadyGlobalCorrected: Boolean = false,
    val previousCorrectionNote: String? = null,
    val parseWarnings: List<String> = emptyList(),
    val sourceFilePath: String? = null,
    val uncompressedKmlBytes: Long = originalKmlXml.length.toLong(),
    val totalPolygonCount: Int = 0,
    val totalLineStringCount: Int = 0,
    val totalPlacemarkCount: Int = 0,
    val isLargeFileStreamedMode: Boolean = false
) {
    val carriagewaySummary: String
        get() {
            val parts = mutableListOf<String>()
            if (hasExistingCentreline) parts.add("Centreline")
            if (hasLhsCarriageway) parts.add("LHS")
            if (hasRhsCarriageway) parts.add("RHS")
            if (hasPolygons) parts.add("Polygons")
            if (hasMultiGeometry) parts.add("MultiGeometry")
            return if (parts.isEmpty()) "Standard Polyline" else parts.joinToString(" • ")
        }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ImportedAlignmentPackage) return false
        return id == other.id && fileName == other.fileName && fileSizeBytes == other.fileSizeBytes
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + fileName.hashCode()
        result = 31 * result + fileSizeBytes.hashCode()
        return result
    }
}

data class CentrelineGap(
    val index: Int,
    val fromPoint: GeoPoint,
    val toPoint: GeoPoint,
    val gapMetres: Double,
    val distanceAlongMetres: Double
)

data class CentrelineResult(
    val id: String,
    val sourceType: CentrelineSourceType,
    val sourceDescription: String,
    val points: List<GeoPoint>,
    val cumulativeDistancesMetres: List<Double>,
    val totalLengthMetres: Double,
    val direction: AlignmentDirection,
    val pairedBoundaryNames: List<String> = emptyList(),
    val excludedGeometryNames: List<String> = emptyList(),
    val gaps: List<CentrelineGap> = emptyList(),
    val warnings: List<String> = emptyList(),
    val averageCorridorWidthMetres: Double? = null,
    val isManuallyAdjusted: Boolean = false,
    val isApproved: Boolean = false
)

enum class ReferenceValidationStatus(val label: String) {
    VERIFIED("Verified"),
    GPS_MATCH_PENDING("GPS Match Pending"),
    LOW_GPS_ACCURACY("Low GPS Accuracy"),
    OFFSET_CONSISTENT("Offset Consistent"),
    OFFSET_VARIATION_DETECTED("Offset Variation Detected"),
    REVIEW_REQUIRED("Review Required"),
    INVALID_REFERENCE("Invalid Reference")
}

enum class ReferenceLocationSource(val label: String) {
    LIVE_GPS("Live GPS"),
    MAP_SELECTION("Map Selection")
}

enum class ConverterPrimaryMode(val label: String) {
    DIRECT_EXPORT("Export KMZ – Direct Conversion"),
    CHAINAGE_CORRECTION("Chainage Correction & Calibration")
}

enum class ChainageCorrectionMethod(val label: String) {
    MANUAL_GLOBAL("Manual Global Correction"),
    LOCATION_BASED("Location-Based Correction")
}

data class AlignmentPreviewStation(
    val label: String,
    val existingChainage: Chainage,
    val correctedChainage: Chainage,
    val offsetMetres: Long,
    val isReferencePoint: Boolean = false,
    val statusLabel: String = "Calculated",
    val isWithinAppliedRange: Boolean = true
)

data class CorrectionReferencePoint(
    val id: String,
    val label: String,
    val latitude: Double,
    val longitude: Double,
    val gpsAccuracyMetres: Float?,
    val locationSource: ReferenceLocationSource,
    val existingFileChainageMetres: Long,
    val actualSiteChainageMetres: Long,
    val distanceAlongCentrelineMetres: Double,
    val lateralDistanceMetres: Double,
    val matchedCarriageway: CarriagewayClass,
    val alignmentDirection: AlignmentDirection,
    val snappedPoint: GeoPoint,
    val timestampMs: Long = System.currentTimeMillis(),
    val status: ReferenceValidationStatus = ReferenceValidationStatus.GPS_MATCH_PENDING,
    val validationMessages: List<String> = emptyList(),
    val isIncludedInModel: Boolean = true,
    val isConsensusOutlier: Boolean = false,
    val deviationFromConsensusMetres: Long? = null
) {
    /** Dynamic signed offset: Offset = Actual Verified Chainage - Existing File Chainage */
    val offsetMetres: Long
        get() = actualSiteChainageMetres - existingFileChainageMetres

    val existingChainage: Chainage
        get() = Chainage(existingFileChainageMetres)

    val actualChainage: Chainage
        get() = Chainage(actualSiteChainageMetres)

    val formattedOffset: String
        get() = formatSignedMetres(offsetMetres)
}

enum class ValidationRangePreset(val label: String, val spanMetres: Double?) {
    RANGE_2_KM("2 km", 2_000.0),
    RANGE_3_KM("3 km", 3_000.0),
    RANGE_5_KM("5 km", 5_000.0),
    RANGE_10_KM("10 km", 10_000.0),
    CUSTOM("Custom Range", null),
    ENTIRE_ALIGNMENT("Entire Alignment", null)
}

data class ValidationRangeConfig(
    val preset: ValidationRangePreset = ValidationRangePreset.ENTIRE_ALIGNMENT,
    val customStartExistingMetres: Long? = null,
    val customEndExistingMetres: Long? = null,
    val centerDistanceAlongMetres: Double? = null
)

data class ValidationRangeSummary(
    val preset: ValidationRangePreset,
    val rangeStartDistanceMetres: Double,
    val rangeEndDistanceMetres: Double,
    val existingStartChainage: Chainage,
    val existingEndChainage: Chainage,
    val correctedStartChainage: Chainage,
    val correctedEndChainage: Chainage,
    val referencesInRangeCount: Int,
    val verifiedReferencesInRangeCount: Int,
    val gpsMatchStatusLabel: String,
    val minOffsetMetres: Long?,
    val maxOffsetMetres: Long?,
    val coverageLengthMetres: Double,
    val unverifiedSectionsCount: Int,
    val unverifiedSummary: String,
    val isValidated: Boolean,
    val notes: List<String> = emptyList()
)

enum class GlobalCorrectionModelType(val label: String) {
    CONSTANT_GLOBAL_OFFSET("Constant Global Offset"),
    VARIABLE_GLOBAL_INTERPOLATED("Variable Global Chainage Correction")
}

enum class ExtrapolationRule(val label: String, val description: String) {
    HOLD_NEAREST_ENDPOINT(
        "Hold Nearest Endpoint Offset",
        "Applies the nearest verified reference offset beyond the first and last calibration points and flags those sections clearly as extrapolated."
    ),
    LEAVE_UNVERIFIED_OUTSIDE_RANGE(
        "Leave Unverified Outside Range",
        "Applies variable correction only between verified references and keeps original chainages outside the verified span, marking them unverified."
    )
}

data class UnverifiedAlignmentSection(
    val startDistanceMetres: Double,
    val endDistanceMetres: Double,
    val existingStartChainage: Chainage,
    val existingEndChainage: Chainage,
    val reason: String,
    val isExtrapolated: Boolean
)

data class GlobalCorrectionModel(
    val modelType: GlobalCorrectionModelType,
    val consistencyToleranceMetres: Double,
    val extrapolationRule: ExtrapolationRule,
    val constantOffsetMetres: Long?,
    val minOffsetMetres: Long,
    val maxOffsetMetres: Long,
    val offsetSpreadMetres: Long,
    val sortedVerifiedReferences: List<CorrectionReferencePoint>,
    val verifiedCoverageStartDistMetres: Double,
    val verifiedCoverageEndDistMetres: Double,
    val unverifiedSections: List<UnverifiedAlignmentSection>,
    val largeGapWarnings: List<String>,
    val geometryOrOrderErrors: List<String>,
    val overallStatus: ReferenceValidationStatus,
    val requiresUserApproval: Boolean,
    val isApprovedByUser: Boolean = false,
    val manualOffsetOverrideMetres: Long? = null,
    val summaryMessage: String,
    val isManualGlobalModel: Boolean = false,
    val consensusOffsetMetres: Long? = null,
    val outlierReferenceIds: List<String> = emptyList(),
    val hasConsensusWithOutliers: Boolean = false,
    val appliedRangeStartDistMetres: Double? = null,
    val appliedRangeEndDistMetres: Double? = null,
    val appliedRangeLabel: String = "Full Alignment"
) {
    val isRangeRestricted: Boolean
        get() = appliedRangeStartDistMetres != null && appliedRangeEndDistMetres != null

    val appliedRangeLengthMetres: Double?
        get() = if (appliedRangeStartDistMetres != null && appliedRangeEndDistMetres != null) {
            (appliedRangeEndDistMetres - appliedRangeStartDistMetres).coerceAtLeast(0.0)
        } else {
            null
        }
}

data class ChainageComparisonRow(
    val label: String,
    val existingValue: String,
    val correctedValue: String,
    val highlight: Boolean = false
)

data class AlignmentSampleInspection(
    val point: GeoPoint,
    val distanceAlongCentrelineMetres: Double,
    val lateralDistanceMetres: Double,
    val existingChainage: Chainage,
    val correctedChainage: Chainage,
    val calculatedOffsetMetres: Long,
    val isWithinVerifiedSpan: Boolean,
    val isExtrapolated: Boolean,
    val matchStatus: String
)

data class ConvertedAlignmentResult(
    val id: String,
    val sourcePackageId: String,
    val originalFileName: String,
    val baseOutputName: String,
    val appliedAtMs: Long,
    val model: GlobalCorrectionModel,
    val centreline: CentrelineResult,
    val originalStartChainage: Chainage,
    val originalEndChainage: Chainage,
    val correctedStartChainage: Chainage,
    val correctedEndChainage: Chainage,
    val correctedPlacemarks: List<CorrectedPlacemarkEntry>,
    val comparisonRows: List<ChainageComparisonRow>,
    val chainageProgressionValid: Boolean,
    val validationNotes: List<String>
)

data class CorrectedPlacemarkEntry(
    val id: String,
    val originalLabel: String,
    val originalChainage: Chainage,
    val correctedChainage: Chainage,
    val offsetMetres: Long,
    val point: GeoPoint,
    val distanceAlongMetres: Double,
    val folderPath: List<String>,
    val description: String,
    val carriagewayClass: CarriagewayClass,
    val isExtrapolated: Boolean,
    val isVerifiedCoverage: Boolean
)

enum class ChainageIntervalPreset(val label: String, val metres: Double?) {
    PRESERVE_EXISTING("Existing", null),
    INTERVAL_100M("100 m", 100.0),
    INTERVAL_250M("250 m", 250.0),
    INTERVAL_500M("500 m", 500.0),
    INTERVAL_1000M("1,000 m", 1_000.0),
    CUSTOM("Custom", null)
}

data class ChainageGenerationConfig(
    val intervalPreset: ChainageIntervalPreset = ChainageIntervalPreset.PRESERVE_EXISTING,
    val customIntervalMetres: Double = 200.0,
    val manualStartChainageMetres: Long? = null,
    val direction: AlignmentDirection = AlignmentDirection.INCREASING,
    val cleanSingleCentrelineOnly: Boolean = true
) {
    val effectiveIntervalMetres: Double?
        get() = when (intervalPreset) {
            ChainageIntervalPreset.PRESERVE_EXISTING -> null
            ChainageIntervalPreset.CUSTOM -> customIntervalMetres.coerceIn(10.0, 10_000.0)
            else -> intervalPreset.metres
        }
}

data class ExportValidationCheck(
    val name: String,
    val passed: Boolean,
    val detail: String
)

data class ExportValidationReport(
    val isValid: Boolean,
    val checks: List<ExportValidationCheck>,
    val summary: String
)

enum class GlobalExportFormat(val label: String, val extension: String) {
    STANDARD_KML("Export Single Centreline KML", "kml"),
    STANDARD_KMZ("Export Single Centreline KMZ", "kmz"),
    CTECS_COMPATIBLE_KMZ("Export CTECS-Compatible KMZ", "kmz")
}

data class ExportedAlignmentArtifact(
    val format: GlobalExportFormat,
    val fileName: String,
    val filePath: String,
    val fileSizeBytes: Long,
    val exportedAtMs: Long,
    val ctecsParserValidated: Boolean,
    val validationSummary: String,
    val validationReport: ExportValidationReport? = null,
    val savedLocationDisplay: String? = null,
    val savedContentUri: String? = null
)

data class ConversionHistoryRecord(
    val id: String,
    val originalFileName: String,
    val convertedFileName: String,
    val existingRangeLabel: String,
    val correctedRangeLabel: String,
    val modelTypeLabel: String,
    val offsetSummary: String,
    val validationRangeLabel: String,
    val centrelineStatus: String,
    val averageGpsAccuracyMetres: Float?,
    val referenceCount: Int,
    val referenceSummaries: List<String>,
    val exportFormats: List<String>,
    val exportedFilePaths: Map<String, String> = emptyMap(),
    val validationStatus: String,
    val createdAtMs: Long
)

fun formatSignedMetres(metres: Long): String {
    val absFormatted = String.format(Locale.US, "%,d", abs(metres))
    return when {
        metres > 0L -> "+$absFormatted m"
        metres < 0L -> "−$absFormatted m"
        else -> "0 m"
    }
}

fun formatFileSizeReadable(bytes: Long): String {
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    }
}

fun formatLengthKmReadable(metres: Double): String {
    return if (metres >= 1000.0) {
        String.format(Locale.US, "%.2f km", metres / 1000.0)
    } else {
        String.format(Locale.US, "%.0f m", metres)
    }
}
