import com.abrah.nightmare.Backend;
import com.abrah.nightmare.BackendProcess;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import kotlin.ResultKt;
import kotlin.coroutines.Continuation;
import kotlin.coroutines.CoroutineContext;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlin.coroutines.intrinsics.IntrinsicsKt;

// Exercise the cold /health request used by HarnessOps.ensureBackend before launching a child.
class CheckColdStart {
    public static void main(String[] args) throws Exception {
        if (BackendProcess.INSTANCE.getSocketName() != null) throw new AssertionError("Expected cold process");
        var done = new CompletableFuture<Backend.Response>();
        Continuation<Backend.Response> callback = new Continuation<>() {
            public CoroutineContext getContext() { return EmptyCoroutineContext.INSTANCE; }
            public void resumeWith(Object value) {
                try {
                    ResultKt.throwOnFailure(value);
                    done.complete((Backend.Response) value);
                } catch (Throwable t) { done.completeExceptionally(t); }
            }
        };
        var result = Backend.INSTANCE.probe("/health", callback);
        if (result != IntrinsicsKt.getCOROUTINE_SUSPENDED()) callback.resumeWith(result);
        var response = done.get(5, TimeUnit.SECONDS);
        if (response.getCode() != -1 || !"Local engine has not started".equals(response.getBody()))
            throw new AssertionError(response.toString());
        System.out.println("Cold /health returned -1 without an exception. Launch can proceed.");
    }
}
