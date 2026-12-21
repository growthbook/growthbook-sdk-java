package growthbook.sdk.java;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import growthbook.sdk.java.callback.TrackingCallback;
import growthbook.sdk.java.model.Experiment;
import growthbook.sdk.java.model.ExperimentResult;
import growthbook.sdk.java.model.GBContext;
import growthbook.sdk.java.multiusermode.GrowthBookClient;
import growthbook.sdk.java.multiusermode.configurations.Options;
import growthbook.sdk.java.multiusermode.configurations.UserContext;
import growthbook.sdk.java.multiusermode.usage.TrackingCallbackWithUser;
import growthbook.sdk.java.testhelpers.TestCasesJsonHelper;
import growthbook.sdk.java.util.GrowthBookJsonUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Runs the shared cases.json {@code urlRedirect} corpus through both entry points. Like the JS SDK's
 * runner, each case records one entry per tracked experiment: whether the user is in it, the
 * assigned variation's {@code urlRedirect}, and the redirect URL the SDK returned.
 */
class UrlRedirectConformanceTest {

    private static final Type EXPERIMENT_LIST = new TypeToken<List<Experiment<JsonObject>>>() {
    }.getType();

    private enum EntryPoint { GROWTH_BOOK, GROWTH_BOOK_CLIENT }

    @ParameterizedTest(name = "{0} [{1}]")
    @MethodSource("cases")
    @DisplayName("Verify: URL redirects match the shared conformance cases")
    void matchesConformanceCase(String name, EntryPoint entryPoint, JsonObject context, JsonArray expected) {
        // Given
        List<Experiment<JsonObject>> experiments = GrowthBookJsonUtils.getInstance().gson
                .fromJson(context.get("experiments"), EXPERIMENT_LIST);
        String url = context.get("url").getAsString();
        String attributes = context.get("attributes").toString();
        List<ExperimentResult<?>> tracked = new ArrayList<>();

        // When
        String redirectUrl = entryPoint == EntryPoint.GROWTH_BOOK
                ? new GrowthBook(GBContext.builder()
                        .attributesJson(attributes)
                        .url(url)
                        .trackingCallback(new RecordingTrackingCallback(tracked))
                        .build())
                        .getRedirectUrl(experiments)
                : new GrowthBookClient(Options.builder()
                        .trackingCallBackWithUser(new RecordingTrackingCallbackWithUser(tracked))
                        .build())
                        .getRedirectUrl(experiments, UserContext.builder().attributesJson(attributes).url(url).build());

        // Then
        JsonArray actual = new JsonArray();
        for (ExperimentResult<?> result : tracked) {
            JsonObject entry = new JsonObject();
            entry.addProperty("inExperiment", result.getInExperiment());
            entry.add("urlRedirect", ((JsonObject) result.getValue()).get("urlRedirect"));
            entry.addProperty("urlWithParams", redirectUrl);
            actual.add(entry);
        }
        assertEquals(expected, actual);
    }

    static Stream<Arguments> cases() {
        List<Arguments> arguments = new ArrayList<>();
        for (JsonElement element : TestCasesJsonHelper.getInstance().urlRedirectTestCases()) {
            JsonArray testCase = element.getAsJsonArray();
            for (EntryPoint entryPoint : EntryPoint.values()) {
                arguments.add(Arguments.of(testCase.get(0).getAsString(), entryPoint,
                        testCase.get(1).getAsJsonObject(), testCase.get(2).getAsJsonArray()));
            }
        }
        return arguments.stream();
    }

    private static final class RecordingTrackingCallback implements TrackingCallback {
        private final List<ExperimentResult<?>> tracked;

        RecordingTrackingCallback(List<ExperimentResult<?>> tracked) {
            this.tracked = tracked;
        }

        @Override
        public <T> void onTrack(Experiment<T> experiment, ExperimentResult<T> experimentResult) {
            tracked.add(experimentResult);
        }
    }

    private static final class RecordingTrackingCallbackWithUser implements TrackingCallbackWithUser {
        private final List<ExperimentResult<?>> tracked;

        RecordingTrackingCallbackWithUser(List<ExperimentResult<?>> tracked) {
            this.tracked = tracked;
        }

        @Override
        public <T> void onTrack(Experiment<T> experiment, ExperimentResult<T> experimentResult, UserContext userContext) {
            tracked.add(experimentResult);
        }
    }
}
