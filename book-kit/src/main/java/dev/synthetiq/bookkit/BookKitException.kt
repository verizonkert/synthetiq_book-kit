package dev.synthetiq.bookkit

/**
 * Structured error codes for all [BookKitException] failures.
 */
enum class ErrorCode {
    INVALID_INDEX,
    INVALID_MANIFEST,
    HASH_MISMATCH,
    HOST_NOT_ALLOWED,
    CAPABILITY_REQUIRED,
    UNSUPPORTED_HANDLER,
    PAGE_BRIDGE_REQUIRED,
    SCRIPT_TOO_LARGE,
    RESPONSE_TOO_LARGE,
    TIMEOUT,
    NETWORK_ERROR,
    MODULE_ERROR,
    BAD_RESULT,
    NOT_FOUND,
    CANCELLED,
}

/**
 * Exception thrown by `synthetiq-book-kit` operations.
 */
class BookKitException(
    val code: ErrorCode,
    message: String? = null,
    cause: Throwable? = null,
) : RuntimeException(if (message != null) "$code: $message" else code.name, cause)
