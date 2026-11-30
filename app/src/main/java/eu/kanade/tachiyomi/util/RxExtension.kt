package eu.kanade.tachiyomi.util

import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import rx.Emitter
import rx.Observable
import rx.Subscriber
import rx.Subscription

suspend fun <T> Observable<T>.awaitSingle(): T = single().awaitOne()

@OptIn(InternalCoroutinesApi::class)
private suspend fun <T> Observable<T>.awaitOne(): T = suspendCancellableCoroutine { cont ->
    val sub: Subscription = subscribe(
        object : Subscriber<T>() {
            override fun onStart() {
                request(1)
            }

            override fun onNext(t: T) {
                cont.resume(t)
            }

            override fun onCompleted() {
                if (cont.isActive) {
                    cont.resumeWithException(IllegalStateException("Should have invoked onNext"))
                }
            }

            override fun onError(e: Throwable) {
                val token = cont.tryResumeWithException(e)
                if (token != null) {
                    cont.completeResume(token)
                }
            }
        }
    )
    cont.invokeOnCancellation { sub.unsubscribe() }
}

@OptIn(DelicateCoroutinesApi::class)
fun <T> runAsObservable(
    backpressureMode: Emitter.BackpressureMode = Emitter.BackpressureMode.NONE,
    block: suspend () -> T,
): Observable<T> {
    return Observable.create(
        { emitter ->
            val job = GlobalScope.launch(Dispatchers.Unconfined, start = CoroutineStart.ATOMIC) {
                try {
                    emitter.onNext(block())
                    emitter.onCompleted()
                } catch (e: Throwable) {
                    if (e !is CancellationException) {
                        emitter.onError(e)
                    } else {
                        emitter.onCompleted()
                    }
                }
            }
            emitter.setCancellation { job.cancel() }
        },
        backpressureMode,
    )
}
