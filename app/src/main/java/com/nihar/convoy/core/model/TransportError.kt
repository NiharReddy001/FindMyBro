package com.nihar.convoy.core.model

/**
 * Typed failure hierarchy returned by [ConvoyTransport] operations.
 */
sealed class TransportError(
    open val message: String,
    open val cause: Throwable? = null,
) {
    data class Network(
        override val message: String,
        override val cause: Throwable? = null,
    ) : TransportError(message, cause)

    data class Auth(
        override val message: String,
        val statusCode: Int = 401,
        override val cause: Throwable? = null,
    ) : TransportError(message, cause)

    data class RoomNotFound(
        val roomCode: String,
        override val message: String = "Room $roomCode not found",
    ) : TransportError(message)

    data class Validation(
        override val message: String,
        override val cause: Throwable? = null,
    ) : TransportError(message, cause)

    data class Server(
        val statusCode: Int,
        override val message: String,
        override val cause: Throwable? = null,
    ) : TransportError(message, cause)

    data class Serialization(
        override val message: String,
        override val cause: Throwable? = null,
    ) : TransportError(message, cause)

    data class Timeout(
        override val message: String = "Request timed out",
        override val cause: Throwable? = null,
    ) : TransportError(message, cause)

    data class Unknown(
        override val message: String,
        override val cause: Throwable? = null,
    ) : TransportError(message, cause)
}

/**
 * Adapts a [TransportError] into a [Throwable] for [Result.failure].
 */
class TransportException(val error: TransportError) : RuntimeException(error.message, error.cause)
