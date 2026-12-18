package dev.synthetiq.bookkit.policy

import dev.synthetiq.bookkit.BookKitException
import dev.synthetiq.bookkit.ErrorCode
import dev.synthetiq.bookkit.model.CatalogIndex
import dev.synthetiq.bookkit.model.ModuleManifest
import java.net.URI
import java.security.MessageDigest

/**
 * Security, integrity, and schema validation helpers.
 */
object SecurityPolicy {

    /**
     * Returns true if [hostA] and [hostB] share the same base domain (last two labels).
     */
    fun isSameBaseDomain(hostA: String, hostB: String): Boolean {
        val a = hostA.trim().lowercase().split('.').filter { it.isNotEmpty() }
        val b = hostB.trim().lowercase().split('.').filter { it.isNotEmpty() }
        if (a.size < 2 || b.size < 2) return false
        return a.takeLast(2) == b.takeLast(2)
    }

    /**
     * Checks whether [host] matches any entry in [allowedHosts].
     * Supports exact hostnames and leading wildcard entries like `*.example.com`.
     */
    fun isAllowedHost(host: String, allowedHosts: List<String>): Boolean {
        val normalized = host.trim().lowercase()
        if (normalized.isEmpty()) return false
        return allowedHosts.any { raw ->
            val allowed = raw.trim().lowercase()
            if (allowed.isEmpty()) {
                false
            } else if (allowed.startsWith("*.")) {
                val suffix = allowed.removePrefix("*.")
                normalized == suffix || normalized.endsWith(".$suffix")
            } else {
                normalized == allowed
            }
        }
    }

    /**
     * Validates that [rawUrl] is a well-formed HTTP/HTTPS URL and matches [allowedHosts]
     * when [enforceHostAllowlist] is enabled.
     */
    fun assertAllowedUrl(
        rawUrl: String,
        allowedHosts: List<String>,
        enforceHostAllowlist: Boolean = true,
    ): URI {
        val uri = try {
            URI(rawUrl)
        } catch (err: Exception) {
            throw BookKitException(ErrorCode.HOST_NOT_ALLOWED, "Invalid URL: $rawUrl", err)
        }

        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") {
            throw BookKitException(
                ErrorCode.HOST_NOT_ALLOWED,
                "Unsupported URL scheme \"$scheme\" for $rawUrl",
            )
        }

        val host = uri.host ?: throw BookKitException(
            ErrorCode.HOST_NOT_ALLOWED,
            "URL is missing host: $rawUrl",
        )

        if (enforceHostAllowlist && !isAllowedHost(host, allowedHosts)) {
            throw BookKitException(
                ErrorCode.HOST_NOT_ALLOWED,
                "Host \"$host\" is not in manifest allowedHosts",
            )
        }

        return uri
    }

    /**
     * Computes lowercase hex SHA-256 digest of [bytes].
     */
    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * Computes lowercase hex SHA-256 digest of UTF-8 [text].
     */
    fun sha256Hex(text: String): String = sha256Hex(text.toByteArray(Charsets.UTF_8))

    /**
     * Verifies that [bytes] matches [expectedSha256].
     */
    fun verifySha256(bytes: ByteArray, expectedSha256: String, label: String) {
        val expected = expectedSha256.trim().lowercase()
        if (expected.isEmpty()) {
            throw BookKitException(ErrorCode.HASH_MISMATCH, "Missing expected SHA-256 for $label")
        }
        val actual = sha256Hex(bytes)
        if (actual != expected) {
            throw BookKitException(
                ErrorCode.HASH_MISMATCH,
                "SHA-256 mismatch for $label: expected $expected, got $actual",
            )
        }
    }

    fun validateCatalogIndex(index: CatalogIndex): CatalogIndex {
        for (entry in index.modules) {
            if (entry.id.isBlank()) {
                throw BookKitException(ErrorCode.INVALID_INDEX, "Catalog entry is missing id")
            }
            if (entry.name.isBlank()) {
                throw BookKitException(ErrorCode.INVALID_INDEX, "Catalog entry \"${entry.id}\" is missing name")
            }
            if (entry.manifest.path.isBlank()) {
                throw BookKitException(ErrorCode.INVALID_INDEX, "Catalog entry \"${entry.id}\" is missing manifest.path")
            }
        }
        return index
    }

    fun validateManifest(manifest: ModuleManifest): ModuleManifest {
        if (manifest.contractVersion != 1) {
            throw BookKitException(
                ErrorCode.INVALID_MANIFEST,
                "Unsupported manifest contractVersion: ${manifest.contractVersion}",
            )
        }
        if (manifest.id.isBlank()) {
            throw BookKitException(ErrorCode.INVALID_MANIFEST, "Manifest is missing id")
        }
        if (manifest.name.isBlank()) {
            throw BookKitException(ErrorCode.INVALID_MANIFEST, "Manifest \"${manifest.id}\" is missing name")
        }
        if (manifest.entry.path.isBlank()) {
            throw BookKitException(ErrorCode.INVALID_MANIFEST, "Manifest \"${manifest.id}\" is missing entry.path")
        }
        return manifest
    }
}
