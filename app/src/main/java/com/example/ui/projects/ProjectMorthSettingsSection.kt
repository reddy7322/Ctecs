package com.example.ui.projects

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.GppMaybe
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ManagedProject
import com.example.model.MoRTHRevision
import com.example.morth.MorthCircularConstants
import com.example.morth.MorthComplianceEngine
import com.example.morth.ProjectMorthSpecProfile
import com.example.morth.ProjectRoadAuthority
import com.example.ui.theme.CtecsTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Project-Specific MoRTH / IRC / IS Specification Settings section inside Project Dashboard.
 *
 * Enforces MoRTH Circular No. 407.29 dated 29 October 2026 (Sixth Revision published Oct 2026,
 * effective for National Highway works from 1 January 2027) without silently replacing
 * Fifth Revision (2013) on existing projects — requires explicit authorised confirmation.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProjectMorthSettingsSection(
    project: ManagedProject,
    onSaveProfile: (ProjectMorthSpecProfile) -> Unit,
    nowMs: Long = System.currentTimeMillis(),
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val isDark = c.isDark
    val cardBg = if (isDark) Color(0xFF000000) else c.surface
    val borderCol = if (isDark) Color(0xFF1A2230) else c.subtleSeparator

    var draft by remember(project.id, project.morthSpecProfile) {
        mutableStateOf(project.morthSpecProfile)
    }
    var pendingSixthRevisionConfirmation by remember { mutableStateOf(false) }

    val applicability = remember(draft, nowMs) {
        MorthComplianceEngine.evaluateRevisionApplicability(draft, nowMs)
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = c.accent,
        unfocusedBorderColor = borderCol,
        focusedLabelColor = c.accent,
        unfocusedLabelColor = c.textMuted,
        focusedTextColor = c.textPrimary,
        unfocusedTextColor = c.textPrimary,
        cursorColor = c.accent
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("project_morth_settings_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Status & Circular 407.29 Summary Header
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(cardBg)
                .border(0.75.dp, borderCol, RoundedCornerShape(12.dp))
                .padding(11.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = if (applicability.requiresAuthorisedConfirmation) Icons.Rounded.GppMaybe else Icons.Rounded.VerifiedUser,
                    contentDescription = null,
                    tint = if (applicability.requiresAuthorisedConfirmation) c.warning else c.accent,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = applicability.statusBadge,
                    color = if (applicability.requiresAuthorisedConfirmation) c.warning else c.accent,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("project_morth_status_badge")
                )
            }
            Text(
                text = applicability.advisoryMessage,
                color = c.textSecondary,
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
            Text(
                text = "${MorthCircularConstants.CIRCULAR_407_29_FULL} · NH Effective: ${MorthCircularConstants.SIXTH_REVISION_NH_EFFECTIVE_DATE_LABEL}",
                color = c.textMuted,
                fontSize = 9.5.sp,
                fontFamily = FontFamily.Monospace
            )
        }

        // Applicable MoRTH Revision Selector
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(cardBg)
                .border(0.75.dp, borderCol, RoundedCornerShape(12.dp))
                .padding(11.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Applicable MoRTH Revision",
                color = c.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MoRTHRevision.entries.forEach { rev ->
                    val selected = draft.selectedRevision == rev
                    val tag = if (rev == MoRTHRevision.SIXTH_REVISION_2026) "morth_rev_sixth" else "morth_rev_fifth"
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (selected) c.accent.copy(alpha = if (isDark) 0.18f else 0.12f)
                                else if (isDark) Color(0xFF0A0E14) else c.elevatedSurface
                            )
                            .border(
                                width = if (selected) 1.dp else 0.7.dp,
                                color = if (selected) c.accent else borderCol,
                                shape = RoundedCornerShape(10.dp)
                            )
                            .clickable {
                                if (rev == MoRTHRevision.SIXTH_REVISION_2026 && !draft.sixthRevisionConfirmedByAuthority) {
                                    pendingSixthRevisionConfirmation = true
                                } else {
                                    pendingSixthRevisionConfirmation = false
                                    draft = draft.copy(
                                        selectedRevision = rev,
                                        contractSpecification = if (rev == MoRTHRevision.FIFTH_REVISION_2013) {
                                            "MoRTH Specifications for Road and Bridge Works (5th Revision, 2013)"
                                        } else {
                                            "MoRTH Specifications for Road and Bridge Works (6th Revision, Oct 2026)"
                                        }
                                    )
                                }
                            }
                            .padding(horizontal = 9.dp, vertical = 8.dp)
                            .testTag(tag),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = rev.shortLabel,
                            color = if (selected) c.accent else c.textPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (rev == MoRTHRevision.SIXTH_REVISION_2026) "Oct 2026 · NH 1 Jan 2027" else "April 2013 · Default",
                            color = c.textMuted,
                            fontSize = 9.5.sp
                        )
                    }
                }
            }

            // Explicit Authorised Confirmation Card before switching existing project to Sixth Revision
            AnimatedVisibility(visible = pendingSixthRevisionConfirmation) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(c.warning.copy(alpha = if (isDark) 0.13f else 0.10f))
                        .border(0.85.dp, c.warning.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                        .padding(10.dp)
                        .testTag("project_morth_sixth_rev_confirm_card"),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Authorised Confirmation Required",
                        color = c.warning,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Per ${MorthCircularConstants.CIRCULAR_407_29_FULL}, MoRTH Sixth Revision (Oct 2026) is effective for NH works from 1 Jan 2027. Confirm that this project's contract / Engineer-in-Charge has authorised switching from Fifth Revision (2013) to Sixth Revision.",
                        color = c.textPrimary,
                        fontSize = 10.5.sp,
                        lineHeight = 14.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Keep 5th Rev",
                            color = c.textSecondary,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(if (isDark) Color(0xFF141A24) else c.surface)
                                .clickable { pendingSixthRevisionConfirmation = false }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                        Text(
                            text = "Confirm Switch to 6th Rev",
                            color = c.onAccent,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(c.accent)
                                .clickable {
                                    val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs))
                                    draft = draft.copy(
                                        selectedRevision = MoRTHRevision.SIXTH_REVISION_2026,
                                        sixthRevisionConfirmedByAuthority = true,
                                        contractSpecification = "MoRTH Specifications for Road and Bridge Works (6th Revision, Oct 2026)",
                                        lastVerifiedDate = draft.lastVerifiedDate.ifBlank { today }
                                    )
                                    pendingSixthRevisionConfirmation = false
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .testTag("project_morth_confirm_sixth_btn")
                        )
                    }
                }
            }

            // Road Authority Selector (evaluates NH vs State PWD / non-NH independently)
            Text(
                text = "Governing Road Authority",
                color = c.textPrimary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ProjectRoadAuthority.entries.forEach { auth ->
                    val selected = draft.roadAuthority == auth
                    Text(
                        text = auth.displayName,
                        color = if (selected) c.accent else c.textSecondary,
                        fontSize = 10.5.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (selected) c.accent.copy(alpha = if (isDark) 0.16f else 0.11f)
                                else if (isDark) Color(0xFF0A0E14) else c.elevatedSurface
                            )
                            .border(0.7.dp, if (selected) c.accent else borderCol, RoundedCornerShape(8.dp))
                            .clickable { draft = draft.copy(roadAuthority = auth) }
                            .padding(horizontal = 9.dp, vertical = 5.dp)
                            .testTag("morth_authority_${auth.name.lowercase(Locale.US)}")
                    )
                }
            }
        }

        // Contract Specification, Amendments, IRC/IS, Project-Specific Notes & Verification
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(cardBg)
                .border(0.75.dp, borderCol, RoundedCornerShape(12.dp))
                .padding(11.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Contract & Project-Specific Governance",
                color = c.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )

            OutlinedTextField(
                value = draft.contractSpecification,
                onValueChange = { draft = draft.copy(contractSpecification = it) },
                label = { Text("Contract Specification", fontSize = 11.sp) },
                singleLine = true,
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = draft.amendments,
                onValueChange = { draft = draft.copy(amendments = it) },
                label = { Text("MoRTH / Contract Amendments", fontSize = 11.sp) },
                placeholder = { Text("e.g. Circular No. 407.29, Addendum-02", fontSize = 11.sp) },
                singleLine = true,
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = draft.ircAndIsReferences,
                onValueChange = { draft = draft.copy(ircAndIsReferences = it) },
                label = { Text("IRC & IS Code References", fontSize = 11.sp) },
                singleLine = true,
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = draft.projectSpecificRequirements,
                onValueChange = { draft = draft.copy(projectSpecificRequirements = it) },
                label = { Text("Project-Specific Technical Requirements", fontSize = 11.sp) },
                minLines = 2,
                maxLines = 3,
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = draft.approvedDeviations,
                onValueChange = { draft = draft.copy(approvedDeviations = it) },
                label = { Text("Approved Deviations (if any)", fontSize = 11.sp) },
                singleLine = true,
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = draft.engineerApprovedInstructions,
                onValueChange = { draft = draft.copy(engineerApprovedInstructions = it) },
                label = { Text("Engineer-in-Charge Approved Instructions", fontSize = 11.sp) },
                minLines = 2,
                maxLines = 3,
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = draft.lastVerifiedDate,
                    onValueChange = { draft = draft.copy(lastVerifiedDate = it) },
                    label = { Text("Verified Date", fontSize = 10.5.sp) },
                    placeholder = { Text("YYYY-MM-DD", fontSize = 10.5.sp) },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = draft.verifiedByAuthority,
                    onValueChange = { draft = draft.copy(verifiedByAuthority = it) },
                    label = { Text("Verified By", fontSize = 10.5.sp) },
                    placeholder = { Text("IE / AE / PM", fontSize = 10.5.sp) },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Button(
            onClick = { onSaveProfile(draft) },
            colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .testTag("project_morth_save_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.size(6.dp))
            Text(
                text = "Save Project MoRTH Specifications",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(Modifier.height(12.dp))
    }
}
