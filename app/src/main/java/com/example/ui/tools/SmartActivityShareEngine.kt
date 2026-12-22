package com.example.ui.tools

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.example.data.SmartActivityEntity
import com.example.location.LocationState
import com.example.model.ChainageMatchResult
import com.example.model.ManagedProject
import com.example.model.ProjectProfile
import com.example.model.RoadSide
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ActivityShareCategory(val displayTitle: String) {
    BC_LAYING("BC Laying"),
    DBM_LAYING("DBM Laying"),
    MILLING("Milling"),
    TACK_COAT("Tack Coat"),
    GLASS_GRID("Glass Grid"),
    ROAD_MARKING("Road Marking"),
    DRAINAGE("Drainage Work"),
    SHOULDER("Shoulder Work"),
    MAINTENANCE("Maintenance Work"),
    GENERAL("Highway Activity")
}

data class SmartActivityShareInput(
    val managedProject: ManagedProject?,
    val projectProfile: ProjectProfile,
    val activityRecord: SmartActivityEntity? = null,
    val activityOverride: String? = null,
    val liveMatchResult: ChainageMatchResult? = null,
    val locationState: LocationState? = null,
    val locationName: String = "",
    val includeGps: Boolean = true,
    val timestampMs: Long = System.currentTimeMillis()
)

data class SmartShareField(
    val label: String,
    val value: String
)

data class SmartActivitySharePreview(
    val category: ActivityShareCategory,
    val headerTitle: String,
    val projectDisplay: String,
    val activityDisplay: String,
    val chainageDisplay: String,
    val fields: List<SmartShareField>,
    val message: String,
    val shareSubject: String
)

enum class ShareDispatchResult {
    OPENED_WHATSAPP,
    OPENED_WHATSAPP_BUSINESS,
    OPENED_NATIVE_CHOOSER_FALLBACK,
    OPENED_NATIVE_CHOOSER,
    FAILED_NO_APP
}

/**
 * Dynamically generates clean, individually tailored highway activity share messages
 * strictly from real active project, saved activity, chainage, and GPS data.
 * Never fabricates values or outputs empty, "NONE", "null", or "undefined" tokens.
 */
object SmartActivityShareGenerator {

    private val INVALID_TOKENS = setOf(
        "none",
        "null",
        "undefined",
        "n/a",
        "na",
        "unknown",
        "--+---",
        "no kmz",
        "no route",
        "-"
    )

    fun cleanText(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        if (trimmed.lowercase(Locale.ROOT) in INVALID_TOKENS) return null
        return trimmed
    }

    fun classifyActivity(rawActivity: String?): ActivityShareCategory {
        val norm = rawActivity?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return when {
            norm.isEmpty() || norm in INVALID_TOKENS -> ActivityShareCategory.GENERAL
            norm.contains("bc") || norm.contains("bituminous concrete") -> ActivityShareCategory.BC_LAYING
            norm.contains("dbm") || norm.contains("dense bituminous") -> ActivityShareCategory.DBM_LAYING
            norm.contains("mill") -> ActivityShareCategory.MILLING
            norm.contains("tack") || norm.contains("prime coat") -> ActivityShareCategory.TACK_COAT
            norm.contains("glass grid") || norm.contains("geogrid") -> ActivityShareCategory.GLASS_GRID
            norm.contains("marking") || norm.contains("thermoplastic") || norm.contains("stud") || norm.contains("sign") ->
                ActivityShareCategory.ROAD_MARKING
            norm.contains("drain") || norm.contains("culvert") || norm.contains("u-duct") ->
                ActivityShareCategory.DRAINAGE
            norm.contains("shoulder") -> ActivityShareCategory.SHOULDER
            norm.contains("maint") || norm == "rm" || norm == "mm" || norm.contains("rectif") || norm.contains("patch") ->
                ActivityShareCategory.MAINTENANCE
            else -> ActivityShareCategory.GENERAL
        }
    }

    private fun formatDimension(value: Double, unit: String, decimals: Int = 2): String? {
        if (!value.isFinite() || value <= 0.0) return null
        val formatted = if (decimals == 0 || (value % 1.0 == 0.0 && unit == "mm")) {
            value.toLong().toString()
        } else {
            val raw = String.format(Locale.US, "%.${decimals}f", value)
            if (unit == "m" && decimals == 2 && raw.endsWith(".00")) raw.removeSuffix(".00") else raw
        }
        return "$formatted $unit"
    }

    private fun formatQuantity(value: Double, unit: String): String? {
        if (!value.isFinite() || value <= 0.0) return null
        val cleanUnit = cleanText(unit) ?: return null
        val num = if (value % 1.0 == 0.0) {
            value.toLong().toString()
        } else {
            String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')
        }
        return "$num $cleanUnit"
    }

    private fun resolveChainageText(
        record: SmartActivityEntity?,
        managedProject: ManagedProject?,
        liveMatch: ChainageMatchResult?
    ): String? {
        val fromCh = cleanText(record?.fromChainage)
        val toCh = cleanText(record?.toChainage)
        if (fromCh != null && toCh != null && !fromCh.equals(toCh, ignoreCase = true)) {
            return "$fromCh to $toCh"
        }
        if (fromCh != null) return fromCh
        if (toCh != null) return toCh

        val subFrom = cleanText(record?.subFromChainage)
        val subTo = cleanText(record?.subToChainage)
        if (subFrom != null && subTo != null && !subFrom.equals(subTo, ignoreCase = true)) {
            return "$subFrom to $subTo"
        }
        if (subFrom != null) return subFrom

        // Current live GPS-matched chainage
        val liveCh = liveMatch?.chainage?.format()?.let(::cleanText)
        if (liveCh != null) return liveCh

        // Project start/end chainage only if no specific activity/live chainage is present
        val pStart = cleanText(managedProject?.startChainage)
        val pEnd = cleanText(managedProject?.endChainage)
        if (pStart != null && pEnd != null && !pStart.equals(pEnd, ignoreCase = true)) {
            return "$pStart to $pEnd"
        }
        return pStart ?: pEnd
    }

    private fun formatActivityLabel(rawActivity: String?, category: ActivityShareCategory): String? {
        val cleaned = cleanText(rawActivity) ?: return null
        return when {
            cleaned.equals("BC", ignoreCase = true) -> "BC Laying"
            cleaned.equals("DBM", ignoreCase = true) -> "DBM Laying"
            category == ActivityShareCategory.GENERAL -> cleaned
            else -> cleaned
        }
    }

    fun generate(input: SmartActivityShareInput): SmartActivitySharePreview {
        val record = input.activityRecord
        val project = input.managedProject
        val profile = input.projectProfile

        val projectId = cleanText(project?.projectCode)
            ?: cleanText(project?.id)
            ?: cleanText(profile.projectId)
            ?: cleanText(record?.projectId)
        val projectName = cleanText(project?.name)
            ?: cleanText(profile.highwayId)
            ?: cleanText(record?.projectName)

        val workType = cleanText(project?.workType) ?: cleanText(profile.workType)
        val stretchName = cleanText(project?.location) ?: cleanText(profile.packageSection)
        val natureOfWork = cleanText(project?.natureOfWork) ?: cleanText(profile.natureOfWork)

        val rawActivity = input.activityOverride
            ?: record?.activityLayer
            ?: profile.activity
        val category = classifyActivity(rawActivity)
        val activityLabel = formatActivityLabel(rawActivity, category)
        val subActivity = cleanText(record?.subActivityName)
            ?: if (input.activityOverride == null) cleanText(profile.subActivity) else null

        val roadSideRaw = record?.side ?: profile.roadSide.takeIf { it != RoadSide.NONE }?.label
        val roadSide = cleanText(roadSideRaw)
        val lane = cleanText(record?.roadSection?.takeUnless {
            it.equals("Main Carriageway", ignoreCase = true) && cleanText(profile.lane) != null
        }) ?: cleanText(profile.lane)
        val roadSection = cleanText(record?.roadSection)

        val chainageText = resolveChainageText(record, project, input.liveMatchResult)

        // Measurements — strictly from real stored record (never fabricated)
        val lengthM = (record?.completedLengthM?.takeIf { it > 0.0 } ?: record?.subLengthM?.takeIf { it > 0.0 }) ?: 0.0
        val widthM = (record?.widthM?.takeIf { it > 0.0 } ?: record?.subWidthM?.takeIf { it > 0.0 }) ?: 0.0
        val depthM = (record?.depthM?.takeIf { it > 0.0 } ?: record?.subDepthM?.takeIf { it > 0.0 }) ?: 0.0
        val thicknessMm = record?.thicknessMm?.takeIf { it > 0.0 } ?: 0.0
        val quantity = record?.quantity?.takeIf { it > 0.0 } ?: 0.0
        val unit = record?.unit.orEmpty()

        val lengthText = formatDimension(lengthM, "m", decimals = 2)
        val widthText = formatDimension(widthM, "m", decimals = 2)
        val thicknessText = when {
            thicknessMm > 0.0 -> formatDimension(thicknessMm, "mm", decimals = 0)
            category == ActivityShareCategory.BC_LAYING ||
                category == ActivityShareCategory.DBM_LAYING ||
                category == ActivityShareCategory.MILLING ||
                category == ActivityShareCategory.SHOULDER ->
                formatDimension(depthM, "mm", decimals = 0)
            else -> null
        }
        val depthText = when {
            depthM > 0.0 && thicknessText == null -> formatDimension(depthM, "m", decimals = 2)
            else -> null
        }
        val quantityText = formatQuantity(quantity, unit)

        val workDesc = cleanText(record?.workDescription)
        val observations = cleanText(record?.siteObservations)
        val qualityIssues = cleanText(record?.qualityIssues)
        val rectification = cleanText(record?.rectificationInstructions)
        val pendingWorks = cleanText(record?.pendingWorks)
        val remarks = cleanText(record?.remarks) ?: cleanText(record?.subComments)
        val machinery = cleanText(record?.machineryDetails)
        val manpower = cleanText(record?.manpowerDetails)

        // Date & Time
        val effectiveTimeMs = record?.timestamp?.takeIf { it > 0L } ?: input.timestampMs
        val dateText = cleanText(record?.dateString)
            ?: SimpleDateFormat("dd MMM yyyy", Locale.US).format(Date(effectiveTimeMs))
        val timeText = when {
            cleanText(record?.startTime) != null && cleanText(record?.endTime) != null ->
                "${record!!.startTime.trim()} – ${record.endTime.trim()}"
            cleanText(record?.startTime) != null -> record!!.startTime.trim()
            else -> SimpleDateFormat("hh:mm a", Locale.US).format(Date(effectiveTimeMs))
        }

        // Location & GPS (optional for privacy)
        val locName = cleanText(input.locationName)
        val gpsPoint = input.locationState?.point?.takeIf {
            input.includeGps &&
                input.locationState.isUsable &&
                it.latitude.isFinite() && it.longitude.isFinite() &&
                it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0
        }
        val gpsText = gpsPoint?.let {
            String.format(Locale.US, "%.5f, %.5f", it.latitude, it.longitude)
        }

        val fields = mutableListOf<SmartShareField>()
        fun addField(label: String, value: String?) {
            val cleaned = cleanText(value) ?: return
            if (fields.none { it.label == label }) {
                fields.add(SmartShareField(label, cleaned))
            }
        }

        // Common Project Info (omits any blank or NONE value)
        addField("Project", projectId ?: projectName)
        if (projectId != null && projectName != null && !projectId.equals(projectName, ignoreCase = true)) {
            addField("Project Name", projectName)
        }
        addField("Work Type", workType)
        addField("Stretch", stretchName)
        addField("Nature of Work", natureOfWork)

        // Activity-specific field ordering & relevance
        addField("Activity", activityLabel)
        addField("Sub-Activity", subActivity)
        addField("Road Side", roadSide)

        when (category) {
            ActivityShareCategory.BC_LAYING -> {
                addField("Lane", lane)
                addField("Chainage", chainageText)
                addField("Length", lengthText)
                addField("Width", widthText)
                addField("Thickness", thicknessText)
                addField("Quantity", quantityText)
                addField("Observations", observations)
                addField("Remarks", remarks)
            }
            ActivityShareCategory.DBM_LAYING -> {
                addField("Lane", lane)
                addField("Chainage", chainageText)
                addField("Laying Details", workDesc ?: roadSection?.takeUnless { it.equals(lane, true) })
                addField("Machinery", machinery)
                addField("Length", lengthText)
                addField("Width", widthText)
                addField("Thickness", thicknessText)
                addField("Quantity", quantityText)
                addField("Observations", observations)
                addField("Quality Issues", qualityIssues)
                addField("Remarks", remarks)
            }
            ActivityShareCategory.MILLING -> {
                addField("Lane", lane)
                addField("Chainage Range", chainageText)
                addField("Milling Details", workDesc ?: machinery)
                addField("Length", lengthText)
                addField("Width", widthText)
                addField("Milling Depth", thicknessText ?: depthText)
                addField("Quantity", quantityText)
                addField("Observations", observations)
                addField("Remarks", remarks)
            }
            ActivityShareCategory.TACK_COAT -> {
                addField("Lane", lane)
                addField("Chainage", chainageText)
                addField("Length", lengthText)
                addField("Width", widthText)
                addField("Quantity", quantityText)
                addField("Application Details", workDesc ?: observations)
                addField("Remarks", remarks)
            }
            ActivityShareCategory.GLASS_GRID -> {
                addField("Lane", lane)
                addField("Chainage", chainageText)
                addField("Length", lengthText)
                addField("Width", widthText)
                addField("Quantity", quantityText)
                addField("Application Details", workDesc ?: observations)
                addField("Remarks", remarks)
            }
            ActivityShareCategory.ROAD_MARKING -> {
                addField("Lane", lane)
                addField("Chainage", chainageText)
                addField("Length", lengthText)
                addField("Width", widthText)
                addField("Quantity", quantityText)
                addField("Marking Details", workDesc ?: observations)
                addField("Remarks", remarks)
            }
            ActivityShareCategory.DRAINAGE -> {
                addField("Chainage", chainageText)
                addField("Length", lengthText)
                addField("Width", widthText)
                addField("Depth", depthText ?: thicknessText)
                addField("Quantity", quantityText)
                addField("Work Details", workDesc)
                addField("Observations", observations)
                addField("Remarks", remarks)
            }
            ActivityShareCategory.SHOULDER -> {
                addField("Chainage", chainageText)
                addField("Length", lengthText)
                addField("Width", widthText)
                addField("Thickness", thicknessText ?: depthText)
                addField("Quantity", quantityText)
                addField("Work Details", workDesc)
                addField("Observations", observations)
                addField("Remarks", remarks)
            }
            ActivityShareCategory.MAINTENANCE -> {
                addField("Lane", lane)
                addField("Chainage", chainageText)
                addField("Work Details", workDesc)
                addField("Rectification", rectification)
                addField("Length", lengthText)
                addField("Width", widthText)
                addField("Quantity", quantityText)
                addField("Observations", observations)
                addField("Pending Works", pendingWorks)
                addField("Remarks", remarks)
            }
            ActivityShareCategory.GENERAL -> {
                addField("Lane", lane)
                addField("Chainage", chainageText)
                addField("Work Details", workDesc)
                addField("Length", lengthText)
                addField("Width", widthText)
                addField("Depth", depthText ?: thicknessText)
                addField("Quantity", quantityText)
                addField("Machinery", machinery)
                addField("Manpower", manpower)
                addField("Observations", observations)
                addField("Remarks", remarks)
            }
        }

        if (input.includeGps) {
            addField("Location", locName)
            addField("GPS", gpsText)
        }
        addField("Date", dateText)
        addField("Time", timeText)

        val headerTitle = when (category) {
            ActivityShareCategory.GENERAL -> "HIGHWAY WORK UPDATE"
            else -> "HIGHWAY WORK UPDATE – ${category.displayTitle.uppercase(Locale.ROOT)}"
        }

        val message = buildString {
            appendLine(headerTitle)
            appendLine()
            fields.forEach { field ->
                appendLine("${field.label}: ${field.value}")
            }
            appendLine()
            append("CTECS – Highway Activity Report")
        }

        val projectDisplay = listOfNotNull(projectId, projectName)
            .distinctBy { it.lowercase(Locale.ROOT) }
            .joinToString(" · ")
            .ifBlank { "No Active Project" }
        val activityDisplay = activityLabel ?: "General Activity"
        val chainageDisplay = chainageText ?: "Unavailable"
        val shareSubject = listOfNotNull(
            "Highway Work Update",
            projectId ?: projectName,
            activityLabel
        ).joinToString(" – ")

        return SmartActivitySharePreview(
            category = category,
            headerTitle = headerTitle,
            projectDisplay = projectDisplay,
            activityDisplay = activityDisplay,
            chainageDisplay = chainageDisplay,
            fields = fields,
            message = message,
            shareSubject = shareSubject
        )
    }
}

object SmartActivityShareHelper {

    private const val WHATSAPP_PACKAGE = "com.whatsapp"
    private const val WHATSAPP_BUSINESS_PACKAGE = "com.whatsapp.w4b"

    fun findInstalledWhatsAppPackage(context: Context): String? {
        val pm = context.packageManager
        for (pkg in listOf(WHATSAPP_PACKAGE, WHATSAPP_BUSINESS_PACKAGE)) {
            val installed = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(pkg, 0)
                }
                true
            } catch (_: PackageManager.NameNotFoundException) {
                false
            }
            if (installed) return pkg
        }
        return null
    }

    fun buildShareIntent(text: String, subject: String? = null): Intent {
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            if (!subject.isNullOrBlank()) {
                putExtra(Intent.EXTRA_SUBJECT, subject)
            }
        }
    }

    fun buildWhatsAppIntent(text: String, packageName: String): Intent {
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            setPackage(packageName)
        }
    }

    fun copyToClipboard(context: Context, text: String, label: String = "Highway Activity Report"): Boolean {
        return try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: return false
            clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
            true
        } catch (_: Exception) {
            false
        }
    }

    fun shareViaNativeSheet(context: Context, text: String, subject: String? = null): ShareDispatchResult {
        return try {
            val chooser = Intent.createChooser(buildShareIntent(text, subject), "Share Highway Activity").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            ShareDispatchResult.OPENED_NATIVE_CHOOSER
        } catch (_: ActivityNotFoundException) {
            ShareDispatchResult.FAILED_NO_APP
        } catch (_: Exception) {
            ShareDispatchResult.FAILED_NO_APP
        }
    }

    fun shareViaWhatsAppOrFallback(
        context: Context,
        text: String,
        subject: String? = null
    ): ShareDispatchResult {
        val pkg = findInstalledWhatsAppPackage(context)
        if (pkg != null) {
            try {
                val intent = buildWhatsAppIntent(text, pkg).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                return if (pkg == WHATSAPP_BUSINESS_PACKAGE) {
                    ShareDispatchResult.OPENED_WHATSAPP_BUSINESS
                } else {
                    ShareDispatchResult.OPENED_WHATSAPP
                }
            } catch (_: Exception) {
                // Fall through to native Android Sharesheet gracefully
            }
        }
        return when (shareViaNativeSheet(context, text, subject)) {
            ShareDispatchResult.OPENED_NATIVE_CHOOSER -> ShareDispatchResult.OPENED_NATIVE_CHOOSER_FALLBACK
            else -> ShareDispatchResult.FAILED_NO_APP
        }
    }
}
