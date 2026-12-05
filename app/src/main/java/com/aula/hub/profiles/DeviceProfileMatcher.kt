package com.aula.hub.profiles

import com.aula.hub.hidraw.HidParsedDescriptor
import com.aula.hub.hidraw.HidReportType
import com.aula.hub.hidraw.HidrawDeviceInfo

/**
 * Matches a [HidrawDeviceInfo] against [DeviceProfile] definitions using
 * VID/PID, parsed HID report descriptor shape, and optional product name hints.
 *
 * Matching never filters out unknown devices and never arbitrarily collapses
 * multiple matching profiles via firstOrNull().
 */
interface DeviceProfileMatcher {
    fun findCandidates(
        device: HidrawDeviceInfo,
        profiles: List<DeviceProfile>
    ): List<DeviceProfileMatch>

    fun resolve(
        device: HidrawDeviceInfo,
        profiles: List<DeviceProfile>
    ): DeviceProfileResolution
}

class DefaultDeviceProfileMatcher : DeviceProfileMatcher {

    override fun findCandidates(
        device: HidrawDeviceInfo,
        profiles: List<DeviceProfile>
    ): List<DeviceProfileMatch> {
        if (device.vendorId <= 0 || device.productId <= 0) {
            return emptyList()
        }

        val matches = mutableListOf<DeviceProfileMatch>()
        for (profile in profiles) {
            val matchedIdentities = profile.identities.filter { identity ->
                matchesIdentity(device, identity)
            }
            if (matchedIdentities.isEmpty()) continue

            // Pick the strongest identity rule within the same profile (descriptor-backed > hint-only).
            val bestIdentity = matchedIdentities.maxByOrNull { identityScore(device, it) }
                ?: continue
            val confidence = computeConfidence(bestIdentity)
            val label = "${profile.displayName} (${bestIdentity.interfaceRoleLabel})"
            matches += DeviceProfileMatch(
                profile = profile,
                matchedIdentity = bestIdentity,
                confidence = confidence,
                displayLabel = label
            )
        }
        return matches
    }

    override fun resolve(
        device: HidrawDeviceInfo,
        profiles: List<DeviceProfile>
    ): DeviceProfileResolution {
        val candidates = findCandidates(device, profiles)
        return when (candidates.size) {
            0 -> DeviceProfileResolution.GenericFallback(
                device = device,
                displayLabel = device.displayTitle
            )
            1 -> DeviceProfileResolution.Matched(candidates.single())
            else -> {
                val probableCandidates = candidates.map { candidate ->
                    if (candidate.confidence == ProfileMatchConfidence.EXACT) {
                        candidate.copy(confidence = ProfileMatchConfidence.PROBABLE)
                    } else {
                        candidate
                    }
                }
                val names = probableCandidates
                    .map { it.profile.displayName }
                    .distinct()
                    .joinToString(" / ")
                DeviceProfileResolution.Ambiguous(
                    candidates = probableCandidates,
                    displayLabel = "Shared HID Profile: $names (${device.vidHex}:${device.pidHex})"
                )
            }
        }
    }

    private fun matchesIdentity(
        device: HidrawDeviceInfo,
        identity: DeviceIdentity
    ): Boolean {
        if (device.vendorId != identity.vendorId || device.productId != identity.productId) {
            return false
        }

        val descriptorRule = identity.descriptorShape
        if (descriptorRule != null) {
            val parsed = device.parsedDescriptor ?: return false
            if (!matchesDescriptorShape(parsed, descriptorRule)) {
                return false
            }
        } else if (identity.interfaceNumberHint != null &&
            device.interfaceNumber != null &&
            device.interfaceNumber != identity.interfaceNumberHint
        ) {
            return false
        }

        val namePattern = identity.productNamePattern
        if (namePattern != null) {
            val candidateNames = listOf(device.usbProductName, device.hidName)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (candidateNames.none { namePattern.containsMatchIn(it) }) {
                return false
            }
        }

        return true
    }

    private fun matchesDescriptorShape(
        parsed: HidParsedDescriptor,
        rule: DescriptorShapeRule
    ): Boolean {
        val hasCollection = parsed.collections.any { col ->
            col.usagePage == rule.usagePage &&
                (rule.usage == null || col.usage == rule.usage)
        }
        if (!hasCollection) return false

        if (rule.featureReportId != null) {
            val actual = parsed.expectedReportBytes(HidReportType.FEATURE, rule.featureReportId)
                ?: return false
            if (rule.featureReportBytes != null && actual != rule.featureReportBytes) return false
            if (rule.minFeatureReportBytes != null && actual < rule.minFeatureReportBytes) return false
        }

        if (rule.outputReportId != null) {
            val actual = parsed.expectedReportBytes(HidReportType.OUTPUT, rule.outputReportId)
                ?: return false
            if (rule.outputReportBytes != null && actual != rule.outputReportBytes) return false
            if (rule.minOutputReportBytes != null && actual < rule.minOutputReportBytes) return false
        }

        if (rule.inputReportId != null) {
            val actual = parsed.expectedReportBytes(HidReportType.INPUT, rule.inputReportId)
                ?: return false
            if (rule.inputReportBytes != null && actual != rule.inputReportBytes) return false
        }

        return true
    }

    private fun computeConfidence(
        identity: DeviceIdentity
    ): ProfileMatchConfidence {
        // Without descriptor shape proof, VID/PID (+ optional name/interface hint) is PROBABLE at best.
        if (identity.descriptorShape == null) {
            return ProfileMatchConfidence.PROBABLE
        }
        // Descriptor shape + VID/PID (+ productNamePattern if configured) matched.
        return ProfileMatchConfidence.EXACT
    }

    private fun identityScore(
        device: HidrawDeviceInfo,
        identity: DeviceIdentity
    ): Int {
        var score = 0
        if (identity.descriptorShape != null) score += 100
        if (identity.productNamePattern != null) score += 20
        if (identity.interfaceNumberHint != null && device.interfaceNumber == identity.interfaceNumberHint) {
            score += 5
        }
        return score
    }
}
