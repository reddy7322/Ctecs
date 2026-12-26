package com.example.backup

import com.example.data.DailyProjectReportEntity
import com.example.data.PhotoRecordEntity
import com.example.data.QcRecordEntity
import com.example.data.RouteEntity
import com.example.data.SmartActivityEntity
import com.example.model.ManagedProject
import com.example.survey.data.SurveyCalibrationEntity
import com.example.survey.data.SurveyMarkerEntity
import com.example.survey.data.SurveyPointEntity
import com.example.survey.data.SurveySessionEntity
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

internal object ProjectPackageRecordCodec {

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format("%02x", b))
        }
        return sb.toString()
    }

    /**
     * Checks whether a Room record belongs to [project] by matching projectId, projectName, or highwayName.
     */
    fun matchesProjectKey(project: ManagedProject, candidateIdOrName: String?): Boolean {
        val candidate = candidateIdOrName?.trim().orEmpty()
        if (candidate.isEmpty()) return false
        return candidate.equals(project.id, ignoreCase = true) ||
            candidate.equals(project.name, ignoreCase = true) ||
            (project.projectCode.isNotBlank() && candidate.equals(project.projectCode, ignoreCase = true)) ||
            (project.highwayName.isNotBlank() && candidate.equals(project.highwayName, ignoreCase = true))
    }

    fun routeEntityToJson(entity: RouteEntity, zipEntryPath: String?): JSONObject = JSONObject().apply {
        put("id", entity.id)
        put("name", entity.name)
        put("fileName", entity.fileName)
        put("markerCount", entity.markerCount)
        if (entity.startChainageMetres != null) put("startChainageMetres", entity.startChainageMetres)
        if (entity.endChainageMetres != null) put("endChainageMetres", entity.endChainageMetres)
        put("minLat", entity.minLat)
        put("maxLat", entity.maxLat)
        put("minLng", entity.minLng)
        put("maxLng", entity.maxLng)
        put("importedAt", entity.importedAt)
        put("zipEntryPath", zipEntryPath ?: "")
    }

    fun activityToJson(entity: SmartActivityEntity): JSONObject = JSONObject().apply {
        put("id", entity.id)
        put("projectId", entity.projectId)
        put("projectName", entity.projectName)
        put("dateString", entity.dateString)
        put("timestamp", entity.timestamp)
        put("workDescription", entity.workDescription)
        put("fromChainage", entity.fromChainage)
        put("toChainage", entity.toChainage)
        put("side", entity.side)
        put("roadSection", entity.roadSection)
        put("activityLayer", entity.activityLayer)
        put("completedLengthM", entity.completedLengthM)
        put("widthM", entity.widthM)
        put("depthM", entity.depthM)
        put("thicknessMm", entity.thicknessMm)
        put("quantity", entity.quantity)
        put("unit", entity.unit)
        put("contractor", entity.contractor)
        put("machineryDetails", entity.machineryDetails)
        put("manpowerDetails", entity.manpowerDetails)
        put("startTime", entity.startTime)
        put("endTime", entity.endTime)
        put("siteObservations", entity.siteObservations)
        put("qualityIssues", entity.qualityIssues)
        put("rectificationInstructions", entity.rectificationInstructions)
        put("pendingWorks", entity.pendingWorks)
        put("remarks", entity.remarks)
        put("photoUris", entity.photoUris)
        put("hasUnresolvedIssues", entity.hasUnresolvedIssues)
        put("subActivityName", entity.subActivityName)
        put("subFromChainage", entity.subFromChainage)
        put("subToChainage", entity.subToChainage)
        put("subLengthM", entity.subLengthM)
        put("subWidthM", entity.subWidthM)
        put("subDepthM", entity.subDepthM)
        put("subComments", entity.subComments)
        put("sideMode", entity.sideMode)
        put("isSideAutoDetected", entity.isSideAutoDetected)
    }

    fun activityFromJson(obj: JSONObject, targetProjectId: String, targetProjectName: String): SmartActivityEntity =
        SmartActivityEntity(
            id = 0,
            projectId = targetProjectId,
            projectName = targetProjectName,
            dateString = obj.optString("dateString", ""),
            timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
            workDescription = obj.optString("workDescription", ""),
            fromChainage = obj.optString("fromChainage", ""),
            toChainage = obj.optString("toChainage", ""),
            side = obj.optString("side", "LHS"),
            roadSection = obj.optString("roadSection", "Main Carriageway"),
            activityLayer = obj.optString("activityLayer", "BC"),
            completedLengthM = obj.optDouble("completedLengthM", 0.0),
            widthM = obj.optDouble("widthM", 0.0),
            depthM = obj.optDouble("depthM", 0.0),
            thicknessMm = obj.optDouble("thicknessMm", 0.0),
            quantity = obj.optDouble("quantity", 0.0),
            unit = obj.optString("unit", "MT"),
            contractor = obj.optString("contractor", ""),
            machineryDetails = obj.optString("machineryDetails", ""),
            manpowerDetails = obj.optString("manpowerDetails", ""),
            startTime = obj.optString("startTime", ""),
            endTime = obj.optString("endTime", ""),
            siteObservations = obj.optString("siteObservations", ""),
            qualityIssues = obj.optString("qualityIssues", ""),
            rectificationInstructions = obj.optString("rectificationInstructions", ""),
            pendingWorks = obj.optString("pendingWorks", ""),
            remarks = obj.optString("remarks", ""),
            photoUris = obj.optString("photoUris", ""),
            hasUnresolvedIssues = obj.optBoolean("hasUnresolvedIssues", false),
            subActivityName = obj.optString("subActivityName", ""),
            subFromChainage = obj.optString("subFromChainage", ""),
            subToChainage = obj.optString("subToChainage", ""),
            subLengthM = obj.optDouble("subLengthM", 0.0),
            subWidthM = obj.optDouble("subWidthM", 0.0),
            subDepthM = obj.optDouble("subDepthM", 0.0),
            subComments = obj.optString("subComments", ""),
            sideMode = obj.optString("sideMode", "Auto"),
            isSideAutoDetected = obj.optBoolean("isSideAutoDetected", false)
        )

    fun qcToJson(entity: QcRecordEntity): JSONObject = JSONObject().apply {
        put("id", entity.id)
        put("type", entity.type)
        put("title", entity.title)
        put("projectId", entity.projectId)
        put("dateString", entity.dateString)
        put("timestamp", entity.timestamp)
        put("chainage", entity.chainage)
        put("side", entity.side)
        put("layer", entity.layer)
        put("detailsJson", entity.detailsJson)
        put("status", entity.status)
        put("photoUri", entity.photoUri)
        put("inspectorName", entity.inspectorName)
        put("remarks", entity.remarks)
    }

    fun qcFromJson(obj: JSONObject, targetProjectId: String): QcRecordEntity = QcRecordEntity(
        id = 0,
        type = obj.optString("type", "QC"),
        title = obj.optString("title", ""),
        projectId = targetProjectId,
        dateString = obj.optString("dateString", ""),
        timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
        chainage = obj.optString("chainage", ""),
        side = obj.optString("side", "LHS"),
        layer = obj.optString("layer", ""),
        detailsJson = obj.optString("detailsJson", ""),
        status = obj.optString("status", "Pass"),
        photoUri = obj.optString("photoUri", ""),
        inspectorName = obj.optString("inspectorName", ""),
        remarks = obj.optString("remarks", "")
    )

    fun dprToJson(entity: DailyProjectReportEntity, attachmentZipPath: String?): JSONObject = JSONObject().apply {
        put("id", entity.id)
        put("projectId", entity.projectId)
        put("projectName", entity.projectName)
        put("reportDate", entity.reportDate)
        put("generatedTimestamp", entity.generatedTimestamp)
        put("dailySummary", entity.dailySummary)
        put("overallRemarks", entity.overallRemarks)
        put("preparedBy", entity.preparedBy)
        put("verifiedBy", entity.verifiedBy)
        put("pdfFilePath", entity.pdfFilePath)
        put("attachmentZipPath", attachmentZipPath ?: "")
        put("activityCount", entity.activityCount)
    }

    fun dprFromJson(
        obj: JSONObject,
        targetProjectId: String,
        targetProjectName: String,
        restoredPdfPath: String
    ): DailyProjectReportEntity = DailyProjectReportEntity(
        id = 0,
        projectId = targetProjectId,
        projectName = targetProjectName,
        reportDate = obj.optString("reportDate", ""),
        generatedTimestamp = obj.optLong("generatedTimestamp", System.currentTimeMillis()),
        dailySummary = obj.optString("dailySummary", ""),
        overallRemarks = obj.optString("overallRemarks", ""),
        preparedBy = obj.optString("preparedBy", ""),
        verifiedBy = obj.optString("verifiedBy", ""),
        pdfFilePath = restoredPdfPath,
        activityCount = obj.optInt("activityCount", 0)
    )

    fun photoToJson(entity: PhotoRecordEntity, mediaZipPath: String?): JSONObject = JSONObject().apply {
        put("id", entity.id)
        put("filePath", entity.filePath)
        put("mediaZipPath", mediaZipPath ?: "")
        put("thumbnailPath", entity.thumbnailPath ?: "")
        put("fileName", entity.fileName)
        put("timestamp", entity.timestamp)
        put("latitude", entity.latitude)
        put("longitude", entity.longitude)
        put("accuracy", entity.accuracy.toDouble())
        put("altitude", entity.altitude)
        if (entity.chainageMetres != null) put("chainageMetres", entity.chainageMetres)
        put("chainageLabel", entity.chainageLabel ?: "")
        put("chainageConfidence", entity.chainageConfidence)
        put("isManualChainage", entity.isManualChainage)
        put("offsetMetres", entity.offsetMetres.toDouble())
        put("highwayId", entity.highwayId)
        put("packageSection", entity.packageSection)
        put("roadSide", entity.roadSide)
        put("lane", entity.lane)
        put("activity", entity.activity)
        put("subActivity", entity.subActivity)
        put("customDescription", entity.customDescription)
        put("inspectorName", entity.inspectorName)
        put("formattedOverlayText", entity.formattedOverlayText)
        put("locationName", entity.locationName)
        if (entity.weatherTempC != null) put("weatherTempC", entity.weatherTempC)
        put("weatherCondition", entity.weatherCondition)
        if (entity.weatherHumidity != null) put("weatherHumidity", entity.weatherHumidity)
        if (entity.weatherWindSpeedKmh != null) put("weatherWindSpeedKmh", entity.weatherWindSpeedKmh)
        if (entity.weatherWindDirDeg != null) put("weatherWindDirDeg", entity.weatherWindDirDeg)
        if (entity.weatherObservedAtMs != null) put("weatherObservedAtMs", entity.weatherObservedAtMs)
        put("weatherSource", entity.weatherSource)
    }

    fun photoFromJson(
        obj: JSONObject,
        targetProjectName: String,
        targetLocation: String,
        restoredFilePath: String
    ): PhotoRecordEntity = PhotoRecordEntity(
        id = 0,
        filePath = restoredFilePath,
        thumbnailPath = obj.optString("thumbnailPath", "").ifBlank { null },
        fileName = obj.optString("fileName", "photo.jpg"),
        timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
        latitude = obj.optDouble("latitude", 0.0),
        longitude = obj.optDouble("longitude", 0.0),
        accuracy = obj.optDouble("accuracy", 0.0).toFloat(),
        altitude = obj.optDouble("altitude", 0.0),
        chainageMetres = if (obj.has("chainageMetres")) obj.optLong("chainageMetres") else null,
        chainageLabel = obj.optString("chainageLabel", "").ifBlank { null },
        chainageConfidence = obj.optString("chainageConfidence", "NO_MATCH"),
        isManualChainage = obj.optBoolean("isManualChainage", false),
        offsetMetres = obj.optDouble("offsetMetres", 0.0).toFloat(),
        highwayId = targetProjectName,
        packageSection = targetLocation.ifBlank { obj.optString("packageSection", "") },
        roadSide = obj.optString("roadSide", "RHS"),
        lane = obj.optString("lane", "I/L"),
        activity = obj.optString("activity", ""),
        subActivity = obj.optString("subActivity", ""),
        customDescription = obj.optString("customDescription", ""),
        inspectorName = obj.optString("inspectorName", ""),
        formattedOverlayText = obj.optString("formattedOverlayText", ""),
        locationName = obj.optString("locationName", ""),
        weatherTempC = if (obj.has("weatherTempC")) obj.optDouble("weatherTempC") else null,
        weatherCondition = obj.optString("weatherCondition", ""),
        weatherHumidity = if (obj.has("weatherHumidity")) obj.optInt("weatherHumidity") else null,
        weatherWindSpeedKmh = if (obj.has("weatherWindSpeedKmh")) obj.optDouble("weatherWindSpeedKmh") else null,
        weatherWindDirDeg = if (obj.has("weatherWindDirDeg")) obj.optInt("weatherWindDirDeg") else null,
        weatherObservedAtMs = if (obj.has("weatherObservedAtMs")) obj.optLong("weatherObservedAtMs") else null,
        weatherSource = obj.optString("weatherSource", "")
    )

    fun surveyBundleToJson(
        session: SurveySessionEntity,
        points: List<SurveyPointEntity>,
        markers: List<SurveyMarkerEntity>,
        calibrations: List<SurveyCalibrationEntity>
    ): JSONObject = JSONObject().apply {
        put("session", JSONObject().apply {
            put("id", session.id)
            put("name", session.name)
            put("projectName", session.projectName)
            put("highwayName", session.highwayName)
            put("roadNumber", session.roadNumber)
            put("stretchName", session.stretchName)
            put("surveyDate", session.surveyDate)
            put("startChainageMetres", session.startChainageMetres)
            if (session.plannedEndChainageMetres != null) put("plannedEndChainageMetres", session.plannedEndChainageMetres)
            put("currentChainageMetres", session.currentChainageMetres)
            put("direction", session.direction)
            put("roadSide", session.roadSide)
            put("lane", session.lane)
            put("customLaneName", session.customLaneName)
            put("centrelineOffsetMetres", session.centrelineOffsetMetres)
            put("offsetSide", session.offsetSide)
            put("isOffsetAuto", session.isOffsetAuto)
            if (session.confirmationIntervalMetres != null) put("confirmationIntervalMetres", session.confirmationIntervalMetres)
            put("lastConfirmedDistanceM", session.lastConfirmedDistanceM)
            put("status", session.status)
            put("totalDistanceTravelledMetres", session.totalDistanceTravelledMetres)
            put("currentSegmentIndex", session.currentSegmentIndex)
            if (session.lastLatitude != null) put("lastLatitude", session.lastLatitude)
            if (session.lastLongitude != null) put("lastLongitude", session.lastLongitude)
            if (session.lastAltitude != null) put("lastAltitude", session.lastAltitude)
            if (session.lastSpeedMps != null) put("lastSpeedMps", session.lastSpeedMps.toDouble())
            if (session.lastBearing != null) put("lastBearing", session.lastBearing.toDouble())
            if (session.lastAccuracy != null) put("lastAccuracy", session.lastAccuracy.toDouble())
            put("createdAt", session.createdAt)
            put("updatedAt", session.updatedAt)
            put("lastSavedAt", session.lastSavedAt)
            put("lockedProjectId", session.lockedProjectId)
            put("lockedProjectName", session.lockedProjectName)
            put("lockedRouteId", session.lockedRouteId)
            put("lockedKmzFileName", session.lockedKmzFileName)
            put("originalChainageRefMetres", session.originalChainageRefMetres)
            put("isProjectLocked", session.isProjectLocked)
            put("parentSurveyId", session.parentSurveyId)
            put("jointStatus", session.jointStatus)
            put("jointConnectionMode", session.jointConnectionMode)
            put("jointMetadataJson", session.jointMetadataJson)
            put("pendingJointReview", session.pendingJointReview)
            put("reconciledMasterCount", session.reconciledMasterCount)
        })
        val ptsArr = JSONArray()
        points.forEach { p ->
            ptsArr.put(JSONObject().apply {
                put("segmentIndex", p.segmentIndex)
                put("latitude", p.latitude)
                put("longitude", p.longitude)
                put("altitude", p.altitude)
                put("accuracy", p.accuracy.toDouble())
                put("speedMps", p.speedMps.toDouble())
                put("bearing", p.bearing.toDouble())
                put("calculatedChainageMetres", p.calculatedChainageMetres)
                put("offsetMetres", p.offsetMetres)
                put("offsetSide", p.offsetSide)
                put("roadSide", p.roadSide)
                put("lane", p.lane)
                put("timestamp", p.timestamp)
                put("isRelocationBoundary", p.isRelocationBoundary)
            })
        }
        put("points", ptsArr)

        val mkArr = JSONArray()
        markers.forEach { m ->
            mkArr.put(JSONObject().apply {
                put("id", m.id)
                put("chainageMetres", m.chainageMetres)
                put("displayChainage", m.displayChainage)
                put("latitude", m.latitude)
                put("longitude", m.longitude)
                put("altitude", m.altitude)
                put("accuracy", m.accuracy.toDouble())
                put("markerType", m.markerType)
                put("roadSide", m.roadSide)
                put("lane", m.lane)
                put("direction", m.direction)
                put("offsetMetres", m.offsetMetres)
                put("offsetSide", m.offsetSide)
                put("isManuallyCalibrated", m.isManuallyCalibrated)
                put("timestamp", m.timestamp)
                put("notes", m.notes)
            })
        }
        put("markers", mkArr)

        val calArr = JSONArray()
        calibrations.forEach { c ->
            calArr.put(JSONObject().apply {
                put("id", c.id)
                put("markerId", c.markerId)
                put("checkpointName", c.checkpointName)
                put("latitude", c.latitude)
                put("longitude", c.longitude)
                put("measuredDistanceMetres", c.measuredDistanceMetres)
                put("originalChainageMetres", c.originalChainageMetres)
                put("knownChainageMetres", c.knownChainageMetres)
                put("driftMetres", c.driftMetres)
                put("timestamp", c.timestamp)
            })
        }
        put("calibrations", calArr)
    }

    data class DecodedSurveyBundle(
        val session: SurveySessionEntity,
        val points: List<SurveyPointEntity>,
        val markers: List<SurveyMarkerEntity>,
        val calibrations: List<SurveyCalibrationEntity>
    )

    fun surveyBundleFromJson(
        obj: JSONObject,
        targetProjectName: String,
        sessionIdSuffix: String = ""
    ): DecodedSurveyBundle? {
        val s = obj.optJSONObject("session") ?: return null
        val origId = s.optString("id", "").ifBlank { return null }
        val newSessionId = if (sessionIdSuffix.isEmpty()) origId else "${origId}_$sessionIdSuffix"

        val session = SurveySessionEntity(
            id = newSessionId,
            name = s.optString("name", "Imported Survey"),
            projectName = targetProjectName,
            highwayName = s.optString("highwayName", targetProjectName),
            roadNumber = s.optString("roadNumber", ""),
            stretchName = s.optString("stretchName", ""),
            surveyDate = s.optString("surveyDate", ""),
            startChainageMetres = s.optLong("startChainageMetres", 0L),
            plannedEndChainageMetres = if (s.has("plannedEndChainageMetres")) s.optLong("plannedEndChainageMetres") else null,
            currentChainageMetres = s.optLong("currentChainageMetres", 0L),
            direction = s.optString("direction", "INCREASING"),
            roadSide = s.optString("roadSide", "RHS"),
            lane = s.optString("lane", "FAST"),
            customLaneName = s.optString("customLaneName", ""),
            centrelineOffsetMetres = s.optDouble("centrelineOffsetMetres", 0.0),
            offsetSide = s.optString("offsetSide", "RIGHT"),
            isOffsetAuto = s.optBoolean("isOffsetAuto", true),
            confirmationIntervalMetres = if (s.has("confirmationIntervalMetres")) s.optLong("confirmationIntervalMetres") else 2000L,
            lastConfirmedDistanceM = s.optDouble("lastConfirmedDistanceM", 0.0),
            status = s.optString("status", "COMPLETED"),
            totalDistanceTravelledMetres = s.optDouble("totalDistanceTravelledMetres", 0.0),
            currentSegmentIndex = s.optInt("currentSegmentIndex", 0),
            lastLatitude = if (s.has("lastLatitude")) s.optDouble("lastLatitude") else null,
            lastLongitude = if (s.has("lastLongitude")) s.optDouble("lastLongitude") else null,
            lastAltitude = if (s.has("lastAltitude")) s.optDouble("lastAltitude") else null,
            lastSpeedMps = if (s.has("lastSpeedMps")) s.optDouble("lastSpeedMps").toFloat() else null,
            lastBearing = if (s.has("lastBearing")) s.optDouble("lastBearing").toFloat() else null,
            lastAccuracy = if (s.has("lastAccuracy")) s.optDouble("lastAccuracy").toFloat() else null,
            createdAt = s.optLong("createdAt", System.currentTimeMillis()),
            updatedAt = s.optLong("updatedAt", System.currentTimeMillis()),
            lastSavedAt = s.optLong("lastSavedAt", System.currentTimeMillis()),
            lockedProjectId = s.optString("lockedProjectId", ""),
            lockedProjectName = s.optString("lockedProjectName", ""),
            lockedRouteId = s.optString("lockedRouteId", ""),
            lockedKmzFileName = s.optString("lockedKmzFileName", ""),
            originalChainageRefMetres = s.optLong("originalChainageRefMetres", s.optLong("startChainageMetres", 0L)),
            isProjectLocked = s.optBoolean("isProjectLocked", false),
            parentSurveyId = s.optString("parentSurveyId", ""),
            jointStatus = s.optString("jointStatus", "IDLE"),
            jointConnectionMode = s.optString("jointConnectionMode", "NONE"),
            jointMetadataJson = s.optString("jointMetadataJson", ""),
            pendingJointReview = s.optBoolean("pendingJointReview", false),
            reconciledMasterCount = s.optInt("reconciledMasterCount", 0)
        )

        val points = buildList {
            obj.optJSONArray("points")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val p = arr.optJSONObject(i) ?: continue
                    add(
                        SurveyPointEntity(
                            id = 0,
                            sessionId = newSessionId,
                            segmentIndex = p.optInt("segmentIndex", 0),
                            latitude = p.optDouble("latitude", 0.0),
                            longitude = p.optDouble("longitude", 0.0),
                            altitude = p.optDouble("altitude", 0.0),
                            accuracy = p.optDouble("accuracy", 0.0).toFloat(),
                            speedMps = p.optDouble("speedMps", 0.0).toFloat(),
                            bearing = p.optDouble("bearing", 0.0).toFloat(),
                            calculatedChainageMetres = p.optLong("calculatedChainageMetres", 0L),
                            offsetMetres = p.optDouble("offsetMetres", 0.0),
                            offsetSide = p.optString("offsetSide", "RIGHT"),
                            roadSide = p.optString("roadSide", "RHS"),
                            lane = p.optString("lane", "FAST"),
                            timestamp = p.optLong("timestamp", System.currentTimeMillis()),
                            isRelocationBoundary = p.optBoolean("isRelocationBoundary", false)
                        )
                    )
                }
            }
        }

        val markers = buildList {
            obj.optJSONArray("markers")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    val mid = m.optString("id", "mk_$i")
                    add(
                        SurveyMarkerEntity(
                            id = if (sessionIdSuffix.isEmpty()) mid else "${mid}_$sessionIdSuffix",
                            sessionId = newSessionId,
                            chainageMetres = m.optLong("chainageMetres", 0L),
                            displayChainage = m.optString("displayChainage", ""),
                            latitude = m.optDouble("latitude", 0.0),
                            longitude = m.optDouble("longitude", 0.0),
                            altitude = m.optDouble("altitude", 0.0),
                            accuracy = m.optDouble("accuracy", 0.0).toFloat(),
                            markerType = m.optString("markerType", "FULL_KM"),
                            roadSide = m.optString("roadSide", "RHS"),
                            lane = m.optString("lane", "FAST"),
                            direction = m.optString("direction", "INCREASING"),
                            offsetMetres = m.optDouble("offsetMetres", 0.0),
                            offsetSide = m.optString("offsetSide", "RIGHT"),
                            isManuallyCalibrated = m.optBoolean("isManuallyCalibrated", false),
                            timestamp = m.optLong("timestamp", System.currentTimeMillis()),
                            notes = m.optString("notes", "")
                        )
                    )
                }
            }
        }

        val calibrations = buildList {
            obj.optJSONArray("calibrations")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val c = arr.optJSONObject(i) ?: continue
                    val cid = c.optString("id", "cal_$i")
                    add(
                        SurveyCalibrationEntity(
                            id = if (sessionIdSuffix.isEmpty()) cid else "${cid}_$sessionIdSuffix",
                            sessionId = newSessionId,
                            markerId = c.optString("markerId", ""),
                            checkpointName = c.optString("checkpointName", ""),
                            latitude = c.optDouble("latitude", 0.0),
                            longitude = c.optDouble("longitude", 0.0),
                            measuredDistanceMetres = c.optDouble("measuredDistanceMetres", 0.0),
                            originalChainageMetres = c.optLong("originalChainageMetres", 0L),
                            knownChainageMetres = c.optLong("knownChainageMetres", 0L),
                            driftMetres = c.optDouble("driftMetres", 0.0),
                            timestamp = c.optLong("timestamp", System.currentTimeMillis())
                        )
                    )
                }
            }
        }

        return DecodedSurveyBundle(session, points, markers, calibrations)
    }
}
