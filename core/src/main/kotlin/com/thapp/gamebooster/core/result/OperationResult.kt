package com.thapp.gamebooster.core.result

sealed interface OperationResult<out T> {

    data class Success<T>(
        val value: T,
    ) : OperationResult<T>

    data class Failure(
        val error: AppError,
    ) : OperationResult<Nothing>

    val isSuccess: Boolean
        get() = this is Success<T>

    val isFailure: Boolean
        get() = this is Failure
}

fun <T> OperationResult<T>.getOrNull(): T? =
    (this as? OperationResult.Success<T>)?.value

fun <T> OperationResult<T>.errorOrNull(): AppError? =
    (this as? OperationResult.Failure)?.error

inline fun <T, R> OperationResult<T>.map(
    transform: (T) -> R,
): OperationResult<R> = when (this) {
    is OperationResult.Success -> OperationResult.Success(transform(value))
    is OperationResult.Failure -> this
}

inline fun <T> OperationResult<T>.onSuccess(
    action: (T) -> Unit,
): OperationResult<T> {
    if (this is OperationResult.Success) action(value)
    return this
}

inline fun <T> OperationResult<T>.onFailure(
    action: (AppError) -> Unit,
): OperationResult<T> {
    if (this is OperationResult.Failure) action(error)
    return this
}
