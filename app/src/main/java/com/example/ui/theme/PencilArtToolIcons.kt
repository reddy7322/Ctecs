package com.example.ui.theme

import androidx.compose.ui.graphics.vector.ImageVector

/**
 * 100% bespoke, manually drafted civil-engineering graphite illustrations for every
 * Quick Access item and every Highway Engineering Tool in CTECS.
 *
 * Designed on a 24x24 drafting grid with HB construction lines, 2B/4B contours,
 * dimension ticks, and authentic highway/survey symbology (no recoloured stock icons).
 */
object PencilArtToolIcons {

    // ------------------------------------------------------------------------
    // QUICK ACCESS TOOLS (8)
    // ------------------------------------------------------------------------

    /** KMZ / KML Converter & Global Chainage: folded drawing sheet + conversion arrows. */
    val KmzConverter: ImageVector by lazy {
        draftVectorIcon("PT_KmzConverter") {
            pencil2B(1.55f) {
                moveTo(3.4f, 5.2f)
                lineTo(13.8f, 4.4f)
                lineTo(14.0f, 15.8f)
                lineTo(3.5f, 16.5f)
                close()
            }
            pencilHB(1.2f) {
                moveTo(5.6f, 13.5f)
                curveTo(7.4f, 9.2f, 9.8f, 12.2f, 12.0f, 7.6f)
            }
            pencil2B(1.6f) {
                moveTo(10.8f, 18.8f)
                lineTo(20.6f, 18.6f)
                moveTo(17.8f, 16.2f)
                lineTo(20.7f, 18.6f)
                lineTo(17.8f, 21.0f)
                moveTo(19.6f, 10.6f)
                lineTo(15.2f, 10.7f)
                moveTo(17.2f, 8.6f)
                lineTo(15.1f, 10.7f)
                lineTo(17.3f, 12.6f)
            }
        }
    }

    /** Survey: surveyor tripod & level scope silhouette. */
    val SurveyTool: ImageVector by lazy {
        draftVectorIcon("PT_SurveyTool") {
            pencil2B(1.6f) {
                moveTo(7.6f, 5.4f)
                lineTo(16.6f, 5.2f)
                lineTo(16.5f, 9.2f)
                lineTo(7.7f, 9.4f)
                close()
                moveTo(12.0f, 9.5f)
                lineTo(6.4f, 20.6f)
                moveTo(12.0f, 9.5f)
                lineTo(17.6f, 20.6f)
                moveTo(12.0f, 9.5f)
                lineTo(12.1f, 20.4f)
            }
            pencilHB(1.2f) {
                moveTo(16.6f, 6.2f)
                lineTo(19.2f, 6.2f)
                lineTo(19.2f, 8.2f)
                lineTo(16.6f, 8.2f)
            }
            pencilGuide {
                moveTo(8.8f, 15.2f)
                lineTo(15.2f, 15.2f)
            }
        }
    }

    /** Notes / DPR: ringed site engineering notebook with ruled lines & pencil tick. */
    val NotesDpr: ImageVector by lazy {
        draftVectorIcon("PT_NotesDpr") {
            pencil2B(1.55f) {
                moveTo(5.2f, 3.8f)
                lineTo(18.6f, 3.9f)
                lineTo(18.4f, 20.4f)
                lineTo(5.4f, 20.3f)
                close()
            }
            pencilHB {
                moveTo(8.2f, 8.2f)
                lineTo(15.6f, 8.1f)
                moveTo(8.2f, 11.6f)
                lineTo(15.6f, 11.7f)
                moveTo(8.2f, 15.0f)
                lineTo(12.6f, 14.9f)
            }
            pencil2B(1.5f) {
                moveTo(13.6f, 18.2f)
                lineTo(19.8f, 12.0f)
                lineTo(21.2f, 13.4f)
                lineTo(15.0f, 19.6f)
                close()
            }
        }
    }

    /** Simple Calculator: drafted keypad grid & display window. */
    val Calculator: ImageVector by lazy {
        draftVectorIcon("PT_Calculator") {
            pencil2B(1.6f) {
                moveTo(5.2f, 3.4f)
                lineTo(18.8f, 3.5f)
                lineTo(18.6f, 20.8f)
                lineTo(5.4f, 20.7f)
                close()
            }
            pencilHB(1.3f) {
                moveTo(7.6f, 6.0f)
                lineTo(16.4f, 6.1f)
                lineTo(16.3f, 9.4f)
                lineTo(7.7f, 9.3f)
                close()
            }
            pencilDot(8.8f, 12.4f, 0.9f)
            pencilDot(12.0f, 12.4f, 0.9f)
            pencilDot(15.2f, 12.4f, 0.9f)
            pencilDot(8.8f, 15.6f, 0.9f)
            pencilDot(12.0f, 15.6f, 0.9f)
            pencilDot(15.2f, 15.6f, 0.9f)
            pencil2B(1.5f) {
                moveTo(8.0f, 18.4f)
                lineTo(16.0f, 18.4f)
            }
        }
    }

    /** Scientific Calculator: f(x) sine curve over engineering axes. */
    val ScientificCalculator: ImageVector by lazy {
        draftVectorIcon("PT_SciCalc") {
            pencilHB(1.25f) {
                moveTo(3.4f, 18.6f)
                lineTo(20.6f, 18.5f)
                moveTo(5.2f, 3.6f)
                lineTo(5.3f, 20.6f)
            }
            pencil2B(1.7f) {
                moveTo(5.4f, 12.4f)
                curveTo(7.8f, 5.2f, 10.6f, 5.2f, 12.6f, 12.2f)
                curveTo(14.6f, 18.8f, 17.4f, 18.4f, 20.0f, 9.6f)
            }
            pencilGuide {
                moveTo(4.0f, 12.2f)
                lineTo(20.2f, 12.2f)
            }
        }
    }

    /** Animated Smart Compass: drafting compass rose & magnetic needle. */
    val SmartCompass: ImageVector by lazy {
        draftVectorIcon("PT_Compass") {
            pencil2B(1.55f) {
                moveTo(12.0f, 3.2f)
                curveTo(17.0f, 3.1f, 20.8f, 7.0f, 20.8f, 12.0f)
                curveTo(20.8f, 17.0f, 16.9f, 20.8f, 12.0f, 20.8f)
                curveTo(7.0f, 20.8f, 3.2f, 17.0f, 3.2f, 12.0f)
                curveTo(3.2f, 7.0f, 7.0f, 3.2f, 12.0f, 3.2f)
            }
            pencil2B(1.55f) {
                moveTo(14.8f, 7.2f)
                lineTo(13.6f, 13.6f)
                lineTo(9.2f, 16.8f)
                lineTo(10.4f, 10.4f)
                close()
            }
            pencilHB {
                moveTo(12.0f, 3.4f)
                lineTo(12.0f, 5.4f)
                moveTo(12.0f, 18.6f)
                lineTo(12.0f, 20.6f)
                moveTo(3.4f, 12.0f)
                lineTo(5.4f, 12.0f)
                moveTo(18.6f, 12.0f)
                lineTo(20.6f, 12.0f)
            }
            pencilDot(12.0f, 12.0f, 1.0f)
        }
    }

    /** Camera Measurement Tools: viewfinder brackets + crosshair + sighting triangle. */
    val CameraTools: ImageVector by lazy {
        draftVectorIcon("PT_CameraTools") {
            pencil2B(1.55f) {
                moveTo(3.6f, 8.2f)
                lineTo(3.6f, 4.4f)
                lineTo(7.6f, 4.4f)
                moveTo(16.4f, 4.4f)
                lineTo(20.4f, 4.4f)
                lineTo(20.4f, 8.2f)
                moveTo(20.4f, 15.8f)
                lineTo(20.4f, 19.6f)
                lineTo(16.4f, 19.6f)
                moveTo(7.6f, 19.6f)
                lineTo(3.6f, 19.6f)
                lineTo(3.6f, 15.8f)
            }
            pencilHB(1.35f) {
                moveTo(7.2f, 15.6f)
                lineTo(16.8f, 15.6f)
                lineTo(16.8f, 8.4f)
                close()
            }
            pencilGuide {
                moveTo(12.0f, 7.0f)
                lineTo(12.0f, 17.0f)
                moveTo(7.0f, 12.0f)
                lineTo(17.0f, 12.0f)
            }
        }
    }

    /** Chainage Alarm: sketched warning bell with acoustic arcs. */
    val ChainageAlarm: ImageVector by lazy {
        draftVectorIcon("PT_ChainageAlarm") {
            pencil2B(1.6f) {
                moveTo(12.0f, 5.2f)
                curveTo(8.4f, 5.2f, 6.4f, 8.0f, 6.4f, 11.6f)
                lineTo(5.6f, 16.8f)
                lineTo(18.4f, 16.8f)
                lineTo(17.6f, 11.6f)
                curveTo(17.6f, 8.0f, 15.6f, 5.2f, 12.0f, 5.2f)
                moveTo(10.0f, 18.6f)
                curveTo(10.4f, 20.4f, 13.6f, 20.4f, 14.0f, 18.6f)
            }
            pencilHB(1.25f) {
                moveTo(4.0f, 7.0f)
                curveTo(2.8f, 9.0f, 2.8f, 11.4f, 4.0f, 13.4f)
                moveTo(20.0f, 7.0f)
                curveTo(21.2f, 9.0f, 21.2f, 11.4f, 20.0f, 13.4f)
                moveTo(12.0f, 2.8f)
                lineTo(12.0f, 5.0f)
            }
        }
    }

    // ------------------------------------------------------------------------
    // SURVEY & GEOMETRY (6)
    // ------------------------------------------------------------------------

    /** Chainage Calculator: highway station baseline with major/minor chainage ticks. */
    val ChainageCalc: ImageVector by lazy {
        draftVectorIcon("PT_ChainageCalc") {
            pencil2B(1.65f) {
                moveTo(3.0f, 13.4f)
                lineTo(21.0f, 13.3f)
                moveTo(5.2f, 8.6f)
                lineTo(5.2f, 17.8f)
                moveTo(12.0f, 6.6f)
                lineTo(12.0f, 18.4f)
                moveTo(18.8f, 8.6f)
                lineTo(18.8f, 17.8f)
            }
            pencilHB(1.2f) {
                moveTo(8.6f, 11.0f)
                lineTo(8.6f, 15.6f)
                moveTo(15.4f, 11.0f)
                lineTo(15.4f, 15.6f)
                moveTo(5.6f, 6.0f)
                lineTo(18.4f, 6.0f)
            }
            pencilGuide {
                moveTo(7.4f, 4.8f)
                lineTo(5.4f, 6.0f)
                lineTo(7.4f, 7.2f)
                moveTo(16.6f, 4.8f)
                lineTo(18.6f, 6.0f)
                lineTo(16.6f, 7.2f)
            }
        }
    }

    /** Distance & Gradient: right-triangle slope/camber profile with % rise arrow. */
    val DistanceGradient: ImageVector by lazy {
        draftVectorIcon("PT_DistGradient") {
            pencil2B(1.65f) {
                moveTo(3.4f, 18.2f)
                lineTo(20.6f, 18.2f)
                lineTo(20.6f, 6.4f)
                close()
            }
            pencilHB(1.2f) {
                moveTo(17.8f, 18.2f)
                lineTo(17.8f, 15.4f)
                lineTo(20.6f, 15.4f)
            }
            pencilGuide {
                moveTo(8.0f, 18.2f)
                curveTo(8.4f, 16.4f, 7.8f, 15.0f, 6.8f, 14.0f)
                moveTo(3.6f, 11.6f)
                lineTo(11.6f, 6.2f)
            }
        }
    }

    /** Curve Calculator: horizontal circular curve with tangent lines & radius arc. */
    val CurveCalc: ImageVector by lazy {
        draftVectorIcon("PT_CurveCalc") {
            pencilGuide(1.0f, 0.55f) {
                moveTo(3.8f, 18.6f)
                lineTo(12.2f, 4.6f)
                lineTo(20.2f, 18.6f)
            }
            pencil2B(1.75f) {
                moveTo(5.0f, 18.4f)
                curveTo(6.4f, 8.6f, 17.6f, 8.6f, 19.0f, 18.4f)
            }
            pencilHB(1.25f) {
                moveTo(12.0f, 18.6f)
                lineTo(12.0f, 11.2f)
                moveTo(10.6f, 12.6f)
                lineTo(12.0f, 11.0f)
                lineTo(13.4f, 12.6f)
            }
            pencilDot(12.0f, 18.8f, 1.0f)
        }
    }

    /** Level Calculator: horizontal sightline to graduated levelling staff. */
    val LevelCalc: ImageVector by lazy {
        draftVectorIcon("PT_LevelCalc") {
            pencil2B(1.55f) {
                moveTo(15.4f, 3.6f)
                lineTo(18.6f, 3.6f)
                lineTo(18.5f, 20.6f)
                lineTo(15.5f, 20.6f)
                close()
                moveTo(3.4f, 10.6f)
                lineTo(15.2f, 10.6f)
            }
            pencilHB(1.25f) {
                moveTo(15.5f, 6.8f)
                lineTo(17.8f, 6.8f)
                moveTo(15.5f, 10.6f)
                lineTo(18.5f, 10.6f)
                moveTo(15.5f, 14.2f)
                lineTo(17.8f, 14.2f)
                moveTo(15.5f, 17.6f)
                lineTo(18.5f, 17.6f)
                moveTo(3.8f, 8.8f)
                lineTo(7.4f, 8.8f)
                lineTo(7.4f, 12.4f)
                lineTo(3.8f, 12.4f)
                close()
            }
            pencilGuide {
                moveTo(12.4f, 9.2f)
                lineTo(14.8f, 10.6f)
                lineTo(12.4f, 12.0f)
            }
        }
    }

    /** Area Calculator: hatched trapezoidal carriageway footprint with dimension bars. */
    val AreaCalc: ImageVector by lazy {
        draftVectorIcon("PT_AreaCalc") {
            pencil2B(1.6f) {
                moveTo(4.0f, 18.0f)
                lineTo(7.2f, 6.0f)
                lineTo(19.6f, 6.2f)
                lineTo(18.0f, 18.2f)
                close()
            }
            pencilGuide(0.95f, 0.5f) {
                moveTo(6.8f, 14.4f)
                lineTo(14.6f, 6.4f)
                moveTo(9.2f, 17.8f)
                lineTo(18.8f, 8.2f)
                moveTo(13.6f, 18.0f)
                lineTo(18.4f, 13.0f)
            }
        }
    }

    /** Volume Calculator: isometric drafted earthwork prism cube. */
    val VolumeCalc: ImageVector by lazy {
        draftVectorIcon("PT_VolumeCalc") {
            pencil2B(1.55f) {
                moveTo(12.0f, 3.6f)
                lineTo(20.0f, 7.8f)
                lineTo(20.0f, 16.4f)
                lineTo(12.0f, 20.6f)
                lineTo(4.0f, 16.4f)
                lineTo(4.0f, 7.8f)
                close()
                moveTo(12.0f, 12.0f)
                lineTo(12.0f, 20.5f)
                moveTo(4.1f, 7.9f)
                lineTo(12.0f, 12.0f)
                lineTo(19.9f, 7.9f)
            }
            pencilGuide(0.9f, 0.45f) {
                moveTo(12.0f, 3.8f)
                lineTo(12.0f, 12.0f)
                moveTo(4.2f, 16.2f)
                lineTo(12.0f, 12.0f)
                lineTo(19.8f, 16.2f)
            }
        }
    }

    // ------------------------------------------------------------------------
    // EARTHWORK & PAVEMENTS (4)
    // ------------------------------------------------------------------------

    /** Earthwork & Embankment: sloped trapezoidal road embankment fill cross-section. */
    val EarthworkEmbankment: ImageVector by lazy {
        draftVectorIcon("PT_Earthwork") {
            pencil2B(1.65f) {
                moveTo(2.8f, 18.4f)
                lineTo(7.4f, 9.6f)
                lineTo(16.6f, 9.6f)
                lineTo(21.2f, 18.4f)
                moveTo(2.2f, 18.6f)
                lineTo(21.8f, 18.6f)
            }
            pencilHB(1.15f) {
                moveTo(6.0f, 13.0f)
                lineTo(18.0f, 13.0f)
                moveTo(4.6f, 15.8f)
                lineTo(19.4f, 15.8f)
            }
            pencilGuide(0.9f, 0.45f) {
                moveTo(9.0f, 9.6f)
                lineTo(7.0f, 18.4f)
                moveTo(15.0f, 9.6f)
                lineTo(17.0f, 18.4f)
            }
        }
    }

    /** Pavement Layers: multi-course stacked highway section (BC / DBM / WMM / GSB). */
    val PavementLayers: ImageVector by lazy {
        draftVectorIcon("PT_PavementLayers") {
            pencil2B(1.6f) {
                moveTo(3.4f, 6.2f)
                lineTo(20.6f, 6.2f)
                lineTo(20.6f, 18.8f)
                lineTo(3.4f, 18.8f)
                close()
            }
            pencilHB(1.3f) {
                moveTo(3.6f, 9.4f)
                lineTo(20.4f, 9.4f)
                moveTo(3.6f, 12.6f)
                lineTo(20.4f, 12.6f)
                moveTo(3.6f, 15.8f)
                lineTo(20.4f, 15.8f)
            }
            pencilGuide(0.9f, 0.5f) {
                moveTo(6.0f, 7.8f)
                lineTo(18.0f, 7.8f)
                moveTo(6.2f, 11.2f)
                lineTo(7.0f, 10.6f)
                moveTo(11.4f, 11.4f)
                lineTo(12.2f, 10.5f)
                moveTo(16.6f, 11.2f)
                lineTo(17.4f, 10.6f)
            }
        }
    }

    /** Tack Coat Test: bitumen spray tray + falling emulsion droplets. */
    val TackCoat: ImageVector by lazy {
        draftVectorIcon("PT_TackCoat") {
            pencil2B(1.55f) {
                moveTo(4.0f, 15.0f)
                lineTo(5.6f, 19.6f)
                lineTo(18.4f, 19.6f)
                lineTo(20.0f, 15.0f)
                close()
            }
            pencilHB(1.35f) {
                moveTo(5.2f, 6.0f)
                lineTo(18.8f, 6.0f)
                moveTo(8.0f, 8.2f)
                lineTo(7.4f, 12.4f)
                moveTo(12.0f, 8.2f)
                lineTo(12.0f, 13.0f)
                moveTo(16.0f, 8.2f)
                lineTo(16.6f, 12.4f)
            }
            pencilDot(8.0f, 16.9f, 0.8f)
            pencilDot(12.0f, 17.2f, 0.8f)
            pencilDot(16.0f, 16.9f, 0.8f)
        }
    }

    /** Prime Coat Test: porous base plate + penetrating spray drops. */
    val PrimeCoat: ImageVector by lazy {
        draftVectorIcon("PT_PrimeCoat") {
            pencil2B(1.55f) {
                moveTo(3.8f, 13.8f)
                lineTo(20.2f, 13.8f)
                lineTo(20.2f, 19.4f)
                lineTo(3.8f, 19.4f)
                close()
            }
            pencil2B(1.45f) {
                moveTo(12.0f, 3.6f)
                curveTo(14.8f, 7.0f, 14.8f, 9.8f, 12.0f, 10.6f)
                curveTo(9.2f, 9.8f, 9.2f, 7.0f, 12.0f, 3.6f)
            }
            pencilGuide {
                moveTo(6.8f, 16.6f)
                lineTo(8.2f, 16.6f)
                moveTo(11.2f, 16.6f)
                lineTo(12.8f, 16.6f)
                moveTo(15.8f, 16.6f)
                lineTo(17.2f, 16.6f)
            }
        }
    }

    // ------------------------------------------------------------------------
    // CONCRETE & STRUCTURES (4)
    // ------------------------------------------------------------------------

    /** Concrete Calculator: structural concrete cube with aggregate speckles. */
    val ConcreteCalc: ImageVector by lazy {
        draftVectorIcon("PT_Concrete") {
            pencil2B(1.6f) {
                moveTo(4.6f, 4.6f)
                lineTo(19.4f, 4.7f)
                lineTo(19.3f, 19.4f)
                lineTo(4.7f, 19.3f)
                close()
            }
            pencilHB(1.2f) {
                moveTo(4.8f, 9.6f)
                lineTo(19.2f, 9.5f)
            }
            pencilDot(8.2f, 13.2f, 0.95f)
            pencilDot(14.8f, 12.8f, 1.05f)
            pencilDot(11.4f, 16.0f, 0.9f)
            pencilDot(16.2f, 16.6f, 0.8f)
            pencilDot(7.8f, 16.8f, 0.8f)
        }
    }

    /** Steel Calculator: crossed rebar / bent stirrup BBS schematic. */
    val SteelRebar: ImageVector by lazy {
        draftVectorIcon("PT_SteelRebar") {
            pencil2B(1.7f) {
                moveTo(4.4f, 16.6f)
                lineTo(16.6f, 4.4f)
                moveTo(7.4f, 19.6f)
                lineTo(19.6f, 7.4f)
            }
            pencilHB(1.25f) {
                moveTo(6.2f, 12.0f)
                lineTo(9.0f, 14.8f)
                moveTo(9.2f, 9.0f)
                lineTo(12.0f, 11.8f)
                moveTo(12.2f, 6.0f)
                lineTo(15.0f, 8.8f)
                moveTo(10.0f, 14.4f)
                lineTo(12.8f, 17.2f)
                moveTo(13.0f, 11.4f)
                lineTo(15.8f, 14.2f)
            }
        }
    }

    /** Joint Calculator: PQC slab joint with dowel bars spanning across crack. */
    val JointDowels: ImageVector by lazy {
        draftVectorIcon("PT_JointDowels") {
            pencil2B(1.55f) {
                moveTo(3.4f, 6.0f)
                lineTo(11.2f, 6.0f)
                lineTo(11.2f, 18.0f)
                lineTo(3.4f, 18.0f)
                close()
                moveTo(12.8f, 6.0f)
                lineTo(20.6f, 6.0f)
                lineTo(20.6f, 18.0f)
                lineTo(12.8f, 18.0f)
                close()
            }
            pencil2B(1.7f) {
                moveTo(7.2f, 9.2f)
                lineTo(16.8f, 9.2f)
                moveTo(7.2f, 14.8f)
                lineTo(16.8f, 14.8f)
            }
        }
    }

    /** Drainage & Culverts: reinforced box culvert cross-section & flow ripple. */
    val DrainageCulvert: ImageVector by lazy {
        draftVectorIcon("PT_Drainage") {
            pencil2B(1.6f) {
                moveTo(3.6f, 6.2f)
                lineTo(20.4f, 6.2f)
                lineTo(20.4f, 18.6f)
                lineTo(3.6f, 18.6f)
                close()
            }
            pencilHB(1.35f) {
                moveTo(6.8f, 9.0f)
                lineTo(17.2f, 9.0f)
                lineTo(17.2f, 16.0f)
                lineTo(6.8f, 16.0f)
                close()
            }
            pencilHB(1.25f) {
                moveTo(8.0f, 13.6f)
                curveTo(9.8f, 12.2f, 11.4f, 14.8f, 13.2f, 13.4f)
                curveTo(14.6f, 12.4f, 15.6f, 13.6f, 16.2f, 13.4f)
            }
        }
    }

    // ------------------------------------------------------------------------
    // MATERIALS & QC TESTS (6)
    // ------------------------------------------------------------------------

    /** Soil & Subgrade Lab: conical flask with liquid meniscus & graduation ticks. */
    val SoilLab: ImageVector by lazy {
        draftVectorIcon("PT_SoilLab") {
            pencil2B(1.6f) {
                moveTo(9.4f, 4.0f)
                lineTo(14.6f, 4.0f)
                moveTo(10.0f, 4.2f)
                lineTo(10.0f, 9.2f)
                lineTo(4.6f, 19.6f)
                lineTo(19.4f, 19.6f)
                lineTo(14.0f, 9.2f)
                lineTo(14.0f, 4.2f)
            }
            pencilHB(1.25f) {
                moveTo(7.4f, 14.4f)
                curveTo(10.2f, 13.4f, 13.4f, 15.2f, 16.6f, 14.2f)
            }
            pencilDot(9.8f, 17.2f, 0.85f)
            pencilDot(13.8f, 16.8f, 0.8f)
        }
    }

    /** Aggregate Quality Tests: crushed stone polyhedrons inside sieve frame. */
    val AggregateTests: ImageVector by lazy {
        draftVectorIcon("PT_Aggregate") {
            pencil2B(1.55f) {
                moveTo(4.2f, 14.2f)
                lineTo(8.0f, 9.6f)
                lineTo(12.2f, 12.6f)
                lineTo(11.4f, 18.2f)
                lineTo(5.0f, 18.0f)
                close()
                moveTo(12.0f, 10.6f)
                lineTo(16.6f, 6.4f)
                lineTo(20.2f, 10.4f)
                lineTo(19.4f, 16.6f)
                lineTo(13.4f, 16.6f)
                close()
            }
            pencilGuide {
                moveTo(3.2f, 20.0f)
                lineTo(20.8f, 20.0f)
            }
        }
    }

    /** Bitumen Binder Testing: needle penetration ring & droplet. */
    val BitumenTests: ImageVector by lazy {
        draftVectorIcon("PT_Bitumen") {
            pencil2B(1.6f) {
                moveTo(12.0f, 3.4f)
                lineTo(12.0f, 11.4f)
                moveTo(10.4f, 10.0f)
                lineTo(12.0f, 12.8f)
                lineTo(13.6f, 10.0f)
            }
            pencil2B(1.55f) {
                moveTo(4.4f, 15.0f)
                lineTo(19.6f, 15.0f)
                lineTo(18.6f, 19.6f)
                lineTo(5.4f, 19.6f)
                close()
            }
            pencilHB(1.25f) {
                moveTo(7.2f, 17.4f)
                lineTo(16.8f, 17.4f)
            }
        }
    }

    /** Asphalt Plant Mix QC: industrial drum dryer + chimney puff. */
    val AsphaltPlantQc: ImageVector by lazy {
        draftVectorIcon("PT_AsphaltPlant") {
            pencil2B(1.55f) {
                moveTo(3.4f, 19.4f)
                lineTo(20.6f, 19.4f)
                moveTo(4.6f, 19.2f)
                lineTo(4.6f, 10.2f)
                lineTo(11.6f, 13.6f)
                lineTo(11.6f, 10.2f)
                lineTo(19.2f, 10.2f)
                lineTo(19.2f, 19.2f)
            }
            pencilHB(1.3f) {
                moveTo(15.2f, 10.0f)
                lineTo(15.6f, 4.6f)
                lineTo(18.4f, 4.6f)
                lineTo(18.8f, 10.0f)
            }
            pencilGuide {
                moveTo(14.8f, 3.2f)
                curveTo(16.0f, 2.0f, 18.2f, 2.2f, 19.4f, 3.4f)
            }
        }
    }

    /** Work-Zone Safety Audit: highway traffic cone + safety shield outline. */
    val SafetyAudit: ImageVector by lazy {
        draftVectorIcon("PT_SafetyAudit") {
            pencil2B(1.6f) {
                moveTo(10.0f, 4.2f)
                lineTo(14.0f, 4.2f)
                lineTo(17.8f, 18.6f)
                lineTo(6.2f, 18.6f)
                close()
                moveTo(3.8f, 19.0f)
                lineTo(20.2f, 19.0f)
            }
            pencilHB(1.3f) {
                moveTo(8.5f, 10.2f)
                lineTo(15.5f, 10.2f)
                moveTo(7.4f, 14.2f)
                lineTo(16.6f, 14.2f)
            }
        }
    }

    /** QC & Inspection Register: clipboard ledger with checkmarks. */
    val QcRegister: ImageVector by lazy {
        draftVectorIcon("PT_QcRegister") {
            pencil2B(1.55f) {
                moveTo(5.4f, 5.2f)
                lineTo(18.6f, 5.2f)
                lineTo(18.5f, 20.2f)
                lineTo(5.5f, 20.1f)
                close()
                moveTo(9.0f, 3.6f)
                lineTo(15.0f, 3.6f)
                lineTo(15.0f, 6.4f)
                lineTo(9.0f, 6.4f)
                close()
            }
            pencilHB(1.35f) {
                moveTo(8.0f, 10.4f)
                lineTo(9.2f, 11.6f)
                lineTo(11.4f, 9.2f)
                moveTo(12.6f, 10.6f)
                lineTo(16.2f, 10.6f)
                moveTo(8.0f, 15.2f)
                lineTo(9.2f, 16.4f)
                lineTo(11.4f, 14.0f)
                moveTo(12.6f, 15.4f)
                lineTo(16.2f, 15.4f)
            }
        }
    }

    // ------------------------------------------------------------------------
    // QUANTITY & EQUIPMENT (4)
    // ------------------------------------------------------------------------

    /** Road Marking & Furniture: perspective lane markings & signpost. */
    val RoadFurniture: ImageVector by lazy {
        draftVectorIcon("PT_RoadFurniture") {
            pencil2B(1.6f) {
                moveTo(3.8f, 19.8f)
                lineTo(9.6f, 5.0f)
                moveTo(20.2f, 19.8f)
                lineTo(14.4f, 5.0f)
            }
            pencilHB(1.5f) {
                moveTo(12.0f, 6.4f)
                lineTo(12.0f, 9.0f)
                moveTo(12.0f, 11.4f)
                lineTo(12.0f, 14.4f)
                moveTo(12.0f, 16.8f)
                lineTo(12.0f, 19.8f)
            }
        }
    }

    /** Equipment Productivity: sketched road roller / paver silhouette. */
    val EquipmentProd: ImageVector by lazy {
        draftVectorIcon("PT_Equipment") {
            pencil2B(1.55f) {
                moveTo(7.4f, 16.2f)
                curveTo(7.4f, 13.8f, 11.4f, 13.8f, 11.4f, 16.2f)
                curveTo(11.4f, 18.8f, 7.4f, 18.8f, 7.4f, 16.2f)
                moveTo(15.2f, 16.0f)
                curveTo(15.2f, 12.6f, 20.6f, 12.6f, 20.6f, 16.0f)
                curveTo(20.6f, 19.4f, 15.2f, 19.4f, 15.2f, 16.0f)
                moveTo(4.0f, 15.8f)
                lineTo(4.2f, 11.2f)
                lineTo(11.2f, 11.2f)
                lineTo(12.8f, 6.6f)
                lineTo(18.0f, 6.6f)
                lineTo(18.4f, 12.6f)
            }
            pencilGuide {
                moveTo(3.2f, 19.8f)
                lineTo(20.8f, 19.8f)
            }
        }
    }

    /** Unit Converter: dual opposing drafting scale arrows. */
    val UnitConverter: ImageVector by lazy {
        draftVectorIcon("PT_UnitConverter") {
            pencil2B(1.6f) {
                moveTo(4.2f, 8.6f)
                lineTo(19.4f, 8.6f)
                moveTo(15.8f, 5.2f)
                lineTo(19.6f, 8.6f)
                lineTo(15.8f, 12.0f)
                moveTo(19.8f, 15.6f)
                lineTo(4.6f, 15.6f)
                moveTo(8.2f, 12.2f)
                lineTo(4.4f, 15.6f)
                lineTo(8.2f, 19.0f)
            }
        }
    }

    /** Working Days & Coordinates: calendar grid + globe latitude crosshair. */
    val SiteUtilities: ImageVector by lazy {
        draftVectorIcon("PT_SiteUtilities") {
            pencil2B(1.55f) {
                moveTo(12.0f, 3.6f)
                curveTo(16.8f, 3.6f, 20.4f, 7.2f, 20.4f, 12.0f)
                curveTo(20.4f, 16.8f, 16.8f, 20.4f, 12.0f, 20.4f)
                curveTo(7.2f, 20.4f, 3.6f, 16.8f, 3.6f, 12.0f)
                curveTo(3.6f, 7.2f, 7.2f, 3.6f, 12.0f, 3.6f)
            }
            pencilHB(1.25f) {
                moveTo(3.8f, 12.0f)
                lineTo(20.2f, 12.0f)
                moveTo(12.0f, 3.8f)
                curveTo(8.6f, 7.4f, 8.6f, 16.6f, 12.0f, 20.2f)
                moveTo(12.0f, 3.8f)
                curveTo(15.4f, 7.4f, 15.4f, 16.6f, 12.0f, 20.2f)
            }
        }
    }

    // ------------------------------------------------------------------------
    // STANDARDS (1)
    // ------------------------------------------------------------------------

    /** MoRTH & IRC Standards: open drafting manual / specification handbook. */
    val StandardsLibrary: ImageVector by lazy {
        draftVectorIcon("PT_Standards") {
            pencil2B(1.55f) {
                moveTo(3.6f, 6.2f)
                curveTo(7.0f, 4.8f, 10.0f, 5.4f, 12.0f, 7.0f)
                lineTo(12.0f, 19.2f)
                curveTo(10.0f, 17.6f, 7.0f, 17.0f, 3.6f, 18.4f)
                close()
                moveTo(20.4f, 6.2f)
                curveTo(17.0f, 4.8f, 14.0f, 5.4f, 12.0f, 7.0f)
                lineTo(12.0f, 19.2f)
                curveTo(14.0f, 17.6f, 17.0f, 17.0f, 20.4f, 18.4f)
                close()
            }
            pencilHB {
                moveTo(5.8f, 10.2f)
                lineTo(9.8f, 10.2f)
                moveTo(5.8f, 13.4f)
                lineTo(9.6f, 13.4f)
                moveTo(14.2f, 10.2f)
                lineTo(18.2f, 10.2f)
                moveTo(14.4f, 13.4f)
                lineTo(18.0f, 13.4f)
            }
        }
    }

    /** Exact 1-to-1 lookup mapping every existing tool ID to its bespoke graphite illustration. */
    fun iconForToolId(toolId: String): ImageVector = when (toolId) {
        // Quick Access
        "kmz_kml_converter" -> KmzConverter
        "survey" -> SurveyTool
        "notes" -> NotesDpr
        "simple_calculator" -> Calculator
        "scientific_calculator" -> ScientificCalculator
        "animated_smart_compass" -> SmartCompass
        "camera_tools" -> CameraTools
        "chainage_alarm" -> ChainageAlarm
        // Survey & Geometry
        "chainage_calc" -> ChainageCalc
        "distance_gradient_calc" -> DistanceGradient
        "curve_calc" -> CurveCalc
        "level_calc" -> LevelCalc
        "area_calc" -> AreaCalc
        "volume_calc" -> VolumeCalc
        // Earthwork & Pavements
        "earthwork_eng" -> EarthworkEmbankment
        "pavement_layers" -> PavementLayers
        "tack_coat_test" -> TackCoat
        "prime_coat_test" -> PrimeCoat
        // Concrete & Structures
        "concrete_calc" -> ConcreteCalc
        "steel_calc" -> SteelRebar
        "joint_calc" -> JointDowels
        "drainage_culverts" -> DrainageCulvert
        // Materials & QC Tests
        "soil_lab_tests" -> SoilLab
        "aggregate_tests" -> AggregateTests
        "bitumen_tests" -> BitumenTests
        "asphalt_plant_qc" -> AsphaltPlantQc
        "safety_inspection" -> SafetyAudit
        "qc_register" -> QcRegister
        // Quantity & Equipment
        "road_furniture" -> RoadFurniture
        "equipment_prod" -> EquipmentProd
        "unit_converter" -> UnitConverter
        "site_utilities" -> SiteUtilities
        // Standards
        "standards_library" -> StandardsLibrary
        else -> ChainageCalc
    }
}
