package com.example.graphics

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.google.android.filament.Engine
import com.google.android.filament.LightManager
import com.google.android.filament.View
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class QualityPreset(val displayName: String) {
    LOW("LOW"),
    MEDIUM("MEDIUM"),
    HIGH("HIGH"),
    ULTRA("ULTRA")
}

enum class RendererBackendPref(val displayName: String) {
    AUTO_VULKAN("VULKAN (AUTO)"),
    OPENGL_ES("OPENGL ES 3.2")
}

data class GraphicsConfig(
    val preset: QualityPreset,
    val dynamicResEnabled: Boolean,
    val dynamicResMinScale: Float,
    val dynamicResMaxScale: Float,
    val dynamicResQuality: View.QualityLevel,
    val ssaoEnabled: Boolean,
    val ssaoQuality: View.QualityLevel,
    val ssaoRadius: Float,
    val ssaoPower: Float,
    val bloomEnabled: Boolean,
    val bloomStrength: Float,
    val bloomLevels: Int,
    val bloomQuality: View.QualityLevel,
    val fogEnabled: Boolean,
    val fogDensity: Float,
    val fogDistance: Float,
    val fogInScatteringStart: Float,
    val fogInScatteringSize: Float,
    val flashlightShadowsEnabled: Boolean,
    val shadowMapSize: Int,
    val antiAliasing: View.AntiAliasing,
    val dithering: View.Dithering,
    val maxPooledLights: Int,
    val targetFps: Int
)

object GraphicsPresets {
    fun forPreset(preset: QualityPreset): GraphicsConfig = when (preset) {
        QualityPreset.LOW -> GraphicsConfig(
            preset = QualityPreset.LOW,
            dynamicResEnabled = true,
            dynamicResMinScale = 0.50f,
            dynamicResMaxScale = 0.75f,
            dynamicResQuality = View.QualityLevel.LOW,
            ssaoEnabled = false,
            ssaoQuality = View.QualityLevel.LOW,
            ssaoRadius = 0.25f,
            ssaoPower = 1.0f,
            bloomEnabled = false,
            bloomStrength = 0.04f,
            bloomLevels = 4,
            bloomQuality = View.QualityLevel.LOW,
            fogEnabled = true,
            fogDensity = 0.036f,
            fogDistance = 9.0f,
            fogInScatteringStart = 0.0f,
            fogInScatteringSize = 0.0f,
            flashlightShadowsEnabled = false,
            shadowMapSize = 0,
            antiAliasing = View.AntiAliasing.NONE,
            dithering = View.Dithering.NONE,
            maxPooledLights = 6,
            targetFps = 30
        )

        QualityPreset.MEDIUM -> GraphicsConfig(
            preset = QualityPreset.MEDIUM,
            dynamicResEnabled = true,
            dynamicResMinScale = 0.65f,
            dynamicResMaxScale = 0.85f,
            dynamicResQuality = View.QualityLevel.MEDIUM,
            ssaoEnabled = false,
            ssaoQuality = View.QualityLevel.LOW,
            ssaoRadius = 0.30f,
            ssaoPower = 1.15f,
            bloomEnabled = true,
            bloomStrength = 0.06f,
            bloomLevels = 4,
            bloomQuality = View.QualityLevel.LOW,
            fogEnabled = true,
            fogDensity = 0.032f,
            fogDistance = 8.0f,
            fogInScatteringStart = 0.0f,
            fogInScatteringSize = 0.0f,
            flashlightShadowsEnabled = true,
            shadowMapSize = 1024,
            antiAliasing = View.AntiAliasing.FXAA,
            dithering = View.Dithering.TEMPORAL,
            maxPooledLights = 8,
            targetFps = 60
        )

        QualityPreset.HIGH -> GraphicsConfig(
            preset = QualityPreset.HIGH,
            dynamicResEnabled = true,
            dynamicResMinScale = 0.78f,
            dynamicResMaxScale = 1.0f,
            dynamicResQuality = View.QualityLevel.HIGH,
            ssaoEnabled = true,
            ssaoQuality = View.QualityLevel.LOW,
            ssaoRadius = 0.40f,
            ssaoPower = 1.35f,
            bloomEnabled = true,
            bloomStrength = 0.10f,
            bloomLevels = 5,
            bloomQuality = View.QualityLevel.MEDIUM,
            fogEnabled = true,
            fogDensity = 0.030f,
            fogDistance = 7.5f,
            fogInScatteringStart = 0.0f,
            fogInScatteringSize = 0.0f,
            flashlightShadowsEnabled = true,
            shadowMapSize = 1024,
            antiAliasing = View.AntiAliasing.FXAA,
            dithering = View.Dithering.TEMPORAL,
            maxPooledLights = 12,
            targetFps = 60
        )

        QualityPreset.ULTRA -> GraphicsConfig(
            preset = QualityPreset.ULTRA,
            dynamicResEnabled = false,
            dynamicResMinScale = 1.0f,
            dynamicResMaxScale = 1.0f,
            dynamicResQuality = View.QualityLevel.ULTRA,
            ssaoEnabled = true,
            ssaoQuality = View.QualityLevel.MEDIUM,
            ssaoRadius = 0.50f,
            ssaoPower = 1.50f,
            bloomEnabled = true,
            bloomStrength = 0.12f,
            bloomLevels = 6,
            bloomQuality = View.QualityLevel.HIGH,
            fogEnabled = true,
            fogDensity = 0.028f,
            fogDistance = 7.0f,
            fogInScatteringStart = 0.0f,
            fogInScatteringSize = 0.0f,
            flashlightShadowsEnabled = true,
            shadowMapSize = 2048,
            antiAliasing = View.AntiAliasing.FXAA,
            dithering = View.Dithering.TEMPORAL,
            maxPooledLights = 14,
            targetFps = 90
        )
    }
}

class GraphicsSettingsManager(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _activePreset = MutableStateFlow(loadSavedPreset())
    val activePreset: StateFlow<QualityPreset> = _activePreset.asStateFlow()

    private val _backendPref = MutableStateFlow(loadSavedBackendPref())
    val backendPref: StateFlow<RendererBackendPref> = _backendPref.asStateFlow()

    val currentConfig: GraphicsConfig
        get() = GraphicsPresets.forPreset(_activePreset.value)

    private fun loadSavedPreset(): QualityPreset {
        val savedName = prefs.getString(KEY_QUALITY_PRESET, QualityPreset.MEDIUM.name)
        return QualityPreset.entries.firstOrNull { it.name == savedName } ?: QualityPreset.MEDIUM
    }

    private fun loadSavedBackendPref(): RendererBackendPref {
        val savedName = prefs.getString(KEY_BACKEND_PREF, RendererBackendPref.AUTO_VULKAN.name)
        return RendererBackendPref.entries.firstOrNull { it.name == savedName }
            ?: RendererBackendPref.AUTO_VULKAN
    }

    fun setPreset(preset: QualityPreset) {
        if (_activePreset.value != preset) {
            _activePreset.value = preset
            prefs.edit().putString(KEY_QUALITY_PRESET, preset.name).apply()
        }
    }

    fun setBackendPref(pref: RendererBackendPref): Boolean {
        if (_backendPref.value != pref) {
            _backendPref.value = pref
            prefs.edit().putString(KEY_BACKEND_PREF, pref.name).commit()
            return true
        }
        return false
    }

    fun recordBackendSwitchStep(step: String, targetPref: RendererBackendPref? = null) {
        val editor = prefs.edit().putString(BackendSwitchBreadcrumb.KEY_LAST_STEP, step)
        if (targetPref != null) {
            editor.putString(BackendSwitchBreadcrumb.KEY_PENDING_TARGET, targetPref.name)
        }
        editor.commit()
    }

    fun clearBackendSwitchBreadcrumb() {
        prefs.edit()
            .remove(BackendSwitchBreadcrumb.KEY_LAST_STEP)
            .remove(BackendSwitchBreadcrumb.KEY_PENDING_TARGET)
            .commit()
    }

    fun loadBackendSwitchBreadcrumb(): Pair<String?, String?> {
        val step = prefs.getString(BackendSwitchBreadcrumb.KEY_LAST_STEP, null)
        val target = prefs.getString(BackendSwitchBreadcrumb.KEY_PENDING_TARGET, null)
        return step to target
    }

    fun applyToFilamentView(
        view: View,
        engine: Engine,
        flashlightEntity: Int,
        anomalyBloomBoost: Float = 0f,
        anomalyFogBoost: Float = 0f,
        fogColor: FloatArray = floatArrayOf(0.011f, 0.014f, 0.016f),
        fogDensityScale: Float = 1.0f,
        fogCutOffDistance: Float = STANDARD_FOG_CUTOFF_M,
        minFogDensity: Float = STANDARD_MIN_FOG_DENSITY
    ) {
        val config = currentConfig

        view.dynamicResolutionOptions = View.DynamicResolutionOptions().apply {
            enabled = config.dynamicResEnabled
            minScale = config.dynamicResMinScale
            maxScale = config.dynamicResMaxScale
            quality = config.dynamicResQuality
        }

        view.ambientOcclusionOptions = View.AmbientOcclusionOptions().apply {
            enabled = config.ssaoEnabled
            quality = config.ssaoQuality
            radius = config.ssaoRadius
            power = config.ssaoPower
            bias = 0.0005f
            resolution = if (config.preset == QualityPreset.ULTRA) 1.0f else 0.5f
        }

        view.bloomOptions = View.BloomOptions().apply {
            enabled = config.bloomEnabled || anomalyBloomBoost > 0.02f
            strength = (config.bloomStrength + anomalyBloomBoost).coerceIn(0.02f, 0.34f)
            levels = config.bloomLevels
            quality = config.bloomQuality
            threshold = true
            highlight = 3.5f
        }

        view.fogOptions = View.FogOptions().apply {
            enabled = config.fogEnabled
            distance = config.fogDistance
            density = (config.fogDensity * fogDensityScale + anomalyFogBoost).coerceIn(minFogDensity, 0.16f)
            height = 0.0f
            heightFalloff = 0.0f
            cutOffDistance = fogCutOffDistance
            inScatteringStart = config.fogInScatteringStart
            inScatteringSize = config.fogInScatteringSize
            fogColorFromIbl = false
            color = fogColor
        }

        view.antiAliasing = config.antiAliasing
        view.dithering = config.dithering
        view.setShadowingEnabled(config.flashlightShadowsEnabled)

        if (flashlightEntity != 0) {
            val lightManager = engine.lightManager
            val instance = lightManager.getInstance(flashlightEntity)
            if (instance != 0) {
                lightManager.setShadowCaster(instance, config.flashlightShadowsEnabled)
                if (config.flashlightShadowsEnabled && config.shadowMapSize > 0) {
                    lightManager.setShadowOptions(
                        instance,
                        LightManager.ShadowOptions().apply {
                            mapSize = config.shadowMapSize
                            normalBias = 2.6f
                            constantBias = 0.0045f
                            shadowNearHint = 0.65f
                            shadowFarHint = 42.0f
                        }
                    )
                }
            }
        }
    }

    companion object {
        private const val PREFS_NAME = "project_unknown_graphics_prefs"
        private const val KEY_QUALITY_PRESET = "quality_preset"
        private const val KEY_BACKEND_PREF = "renderer_backend_pref"

        // Tunable sightline & atmospheric visibility constants (subject to VK + GLES 3.2 device QA)
        const val CAMERA_NEAR_M = 0.10
        const val STANDARD_CAMERA_FAR_M = 200.0
        const val CAVERN_CAMERA_FAR_M = 380.0
        const val STANDARD_FOG_CUTOFF_M = 120.0f
        const val STANDARD_MIN_FOG_DENSITY = 0.015f
        const val CAVERN_FOG_CUTOFF_M = 340.0f
        const val CAVERN_FOG_DENSITY = 0.0085f
        const val CAVERN_FOG_R = 0.022f
        const val CAVERN_FOG_G = 0.027f
        const val CAVERN_FOG_B = 0.034f
    }
}

@Composable
fun GraphicsSettingsModal(
    activePreset: QualityPreset,
    backendPref: RendererBackendPref,
    fps: Int,
    backendLabel: String,
    onSelectPreset: (QualityPreset) -> Unit,
    onSelectBackend: (RendererBackendPref) -> Unit,
    onDismiss: () -> Unit
) {
    val config = GraphicsPresets.forPreset(activePreset)
    val showCredits = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xB8050708)),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth(0.88f)
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp)),
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
            tonalElevation = 8.dp
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.settings_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("close_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.settings_close),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    QualityPreset.entries.forEach { preset ->
                        val selected = preset == activePreset
                        val tag = "preset_${preset.name.lowercase()}_button"
                        if (selected) {
                            Button(
                                onClick = { onSelectPreset(preset) },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag(tag),
                                shape = RoundedCornerShape(6.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                )
                            ) {
                                Text(
                                    text = preset.displayName,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        } else {
                            OutlinedButton(
                                onClick = { onSelectPreset(preset) },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag(tag),
                                shape = RoundedCornerShape(6.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Text(
                                    text = preset.displayName,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RendererBackendPref.entries.forEach { pref ->
                        val selected = pref == backendPref
                        val tag = "backend_${pref.name.lowercase()}_button"
                        if (selected) {
                            Button(
                                onClick = { onSelectBackend(pref) },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag(tag),
                                shape = RoundedCornerShape(6.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.secondary,
                                    contentColor = MaterialTheme.colorScheme.onSecondary
                                )
                            ) {
                                Text(
                                    text = pref.displayName,
                                    color = MaterialTheme.colorScheme.onSecondary,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        } else {
                            OutlinedButton(
                                onClick = { onSelectBackend(pref) },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag(tag),
                                shape = RoundedCornerShape(6.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Text(
                                    text = pref.displayName,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        TelemetryRow("ACTIVE API BACKEND", backendLabel)
                        TelemetryRow("LIVE FRAME RATE", "$fps FPS (TARGET ${config.targetFps})")
                        TelemetryRow(
                            "DYNAMIC RESOLUTION",
                            if (config.dynamicResEnabled) {
                                "ON (${(config.dynamicResMinScale * 100).toInt()}%–${(config.dynamicResMaxScale * 100).toInt()}%)"
                            } else {
                                "NATIVE 100%"
                            }
                        )
                        TelemetryRow(
                            "AMBIENT OCCLUSION",
                            if (config.ssaoEnabled) "SSAO ${config.ssaoQuality.name}" else "OFF"
                        )
                        TelemetryRow(
                            "BLOOM / FOG",
                            "${if (config.bloomEnabled) "BLOOM ${config.bloomQuality.name}" else "BLOOM OFF"} | DARK EXP FOG"
                        )
                        TelemetryRow(
                            "FLASHLIGHT SHADOWS",
                            if (config.flashlightShadowsEnabled) "${config.shadowMapSize}x${config.shadowMapSize}" else "OFF"
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { showCredits.value = true },
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("open_credits_button"),
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.onSurface
                        )
                    ) {
                        Text(
                            text = "CREDITS",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Button(
                        onClick = onDismiss,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("resume_game_button"),
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Text(
                            text = stringResource(R.string.settings_close),
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
        if (showCredits.value) {
            CreditsModal(onDismiss = { showCredits.value = false })
        }
    }
}

@Composable
private fun TelemetryRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary
        )
    }
}
