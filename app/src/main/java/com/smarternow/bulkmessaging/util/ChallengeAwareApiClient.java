package com.smarternow.bulkmessaging.util;

import android.os.Handler;
import android.os.Looper;

import java.io.IOException;
import java.util.Locale;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Retries only recognisable HTML bot-verification responses.
 *
 * This does not solve JavaScript challenges. It gives a challenge that clears
 * independently up to 30 seconds to expire, then repeats safe requests.
 * Use only for idempotent/read-only operations such as login and tenant listing.
 */
public final class ChallengeAwareApiClient {
    public static final int MAX_RETRIES = 6;
    public static final long RETRY_DELAY_MS = 5_000L;

    public interface RetryListener {
        void onRetry(int retryNumber, int maxRetries);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private ChallengeAwareApiClient() { }

    public static void execute(OkHttpClient client, Request request,
                               Callback callback, RetryListener listener) {
        executeAttempt(client, request, callback, listener, 0);
    }

    private static void executeAttempt(OkHttpClient client, Request request,
                                       Callback callback, RetryListener listener,
                                       int retriesUsed) {
        Call call = client.newCall(request);
        call.enqueue(new Callback() {
            @Override
            public void onFailure(Call failedCall, IOException error) {
                callback.onFailure(failedCall, error);
            }

            @Override
            public void onResponse(Call completedCall, Response response) throws IOException {
                if (!isBotChallenge(response) || retriesUsed >= MAX_RETRIES) {
                    callback.onResponse(completedCall, response);
                    return;
                }

                response.close();
                int retryNumber = retriesUsed + 1;
                if (listener != null) {
                    MAIN.post(() -> listener.onRetry(retryNumber, MAX_RETRIES));
                }

                MAIN.postDelayed(
                        () -> executeAttempt(client, request, callback, listener, retryNumber),
                        RETRY_DELAY_MS
                );
            }
        });
    }

    /**
     * A normal HTML error page is not enough to trigger retries. Require both
     * an HTML response and a recognisable browser/bot-verification marker.
     */
    static boolean isBotChallenge(Response response) throws IOException {
        String challengeHeader = response.header("cf-mitigated", "");
        if ("challenge".equalsIgnoreCase(challengeHeader)) return true;

        String contentType = response.header("Content-Type", "").toLowerCase(Locale.ROOT);
        if (!contentType.contains("html")) return false;

        String html = response.peekBody(32 * 1024L).string().toLowerCase(Locale.ROOT);
        String[] markers = {
                "checking your browser",
                "verify you are human",
                "verification required",
                "performing security verification",
                "just a moment",
                "attention required",
                "cf-chl-",
                "challenge-platform",
                "bot verification",
                "automated access"
        };

        for (String marker : markers) {
            if (html.contains(marker)) return true;
        }
        return false;
    }
}
