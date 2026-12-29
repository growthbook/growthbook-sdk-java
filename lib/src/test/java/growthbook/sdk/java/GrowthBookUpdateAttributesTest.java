package growthbook.sdk.java;

import com.google.gson.JsonObject;
import growthbook.sdk.java.model.GBContext;
import growthbook.sdk.java.model.StickyAssignmentsDocument;
import growthbook.sdk.java.multiusermode.configurations.Options;
import growthbook.sdk.java.stickyBucketing.InMemoryStickyBucketServiceImpl;
import growthbook.sdk.java.stickyBucketing.StickyBucketService;
import growthbook.sdk.java.util.GrowthBookJsonUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GrowthBookUpdateAttributesTest {

    private static final String PRO_ONLY_FEATURE =
            "{\"pro-only\":{\"defaultValue\":false,\"rules\":[{\"condition\":{\"plan\":\"pro\"},\"force\":true}]}}";

    @Test
    @DisplayName("Verify: updateAttributes adds, overwrites and removes keys and keeps the others")
    void mergesIntoCurrentAttributes() {
        // Given
        GBContext context = contextWith("{\"id\":\"1\",\"plan\":\"free\",\"beta\":true}");
        GrowthBook subject = new GrowthBook(context);

        // When
        subject.updateAttributes("{\"plan\":\"pro\",\"country\":\"UA\",\"beta\":null}");

        // Then
        assertEquals(json("{\"id\":\"1\",\"plan\":\"pro\",\"country\":\"UA\"}"), context.getAttributes());
        assertEquals(context.getAttributes(), json(context.getAttributesJson()));
    }

    @Test
    @DisplayName("Verify: updateAttributes replaces a nested object as a whole")
    void replacesNestedObject() {
        // Given
        GBContext context = contextWith("{\"company\":{\"id\":\"c1\",\"size\":10}}");

        // When
        new GrowthBook(context).updateAttributes("{\"company\":{\"id\":\"c2\"}}");

        // Then
        assertEquals(json("{\"company\":{\"id\":\"c2\"}}"), context.getAttributes());
    }

    @Test
    @DisplayName("Verify: the next evaluation uses the merged attributes")
    void nextEvaluationUsesMergedAttributes() {
        // Given
        GrowthBook subject = new GrowthBook(GBContext.builder()
                .featuresJson(PRO_ONLY_FEATURE)
                .attributesJson("{\"id\":\"1\",\"plan\":\"free\"}")
                .build());
        assertFalse(subject.isOn("pro-only"));

        // When
        subject.updateAttributes("{\"plan\":\"pro\"}");

        // Then
        assertTrue(subject.isOn("pro-only"));
    }

    @Test
    @DisplayName("Verify: attributes supplied as a JsonObject are kept, and neither object is modified")
    void keepsAttributesSuppliedAsObject() {
        // Given
        GBContext context = GBContext.builder().build();
        JsonObject initial = json("{\"id\":\"1\",\"plan\":\"free\"}");
        context.setAttributes(initial);
        GrowthBook subject = new GrowthBook(context);
        JsonObject changes = json("{\"plan\":\"pro\"}");

        // When
        subject.updateAttributes(changes);
        changes.addProperty("plan", "changed-later");

        // Then
        assertEquals(json("{\"id\":\"1\",\"plan\":\"pro\"}"), context.getAttributes());
        assertEquals(json("{\"id\":\"1\",\"plan\":\"free\"}"), initial);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "not-json{", "[1,2]", "{}", "null"})
    @DisplayName("Verify: null, malformed, non-object or empty input changes nothing and reloads nothing")
    void ignoresInputWithNothingToMerge(String input) {
        // Given
        RecordingStickyBucketService service = new RecordingStickyBucketService();
        GBContext context = stickyContext(service);
        GrowthBook subject = new GrowthBook(context);
        service.requested.clear();

        // When
        subject.updateAttributes(input);
        subject.updateAttributes((JsonObject) null);

        // Then
        assertEquals(json("{\"id\":\"1\",\"plan\":\"free\"}"), context.getAttributes());
        assertTrue(service.requested.isEmpty());
    }

    @Test
    @DisplayName("Verify: sticky bucket documents are loaded again for the merged attributes")
    void reloadsStickyBucketsForMergedAttributes() {
        // Given
        RecordingStickyBucketService service = new RecordingStickyBucketService();
        GrowthBook subject = new GrowthBook(stickyContext(service));
        service.requested.clear();

        // When
        subject.updateAttributes("{\"id\":\"2\"}");

        // Then
        assertEquals(Collections.singletonList(Collections.singletonMap("id", "2")), service.requested);
    }

    @Test
    @DisplayName("Verify: updateAttributes gives the same result as Options.updateGlobalAttributes")
    void matchesGlobalAttributeMerge() {
        // Given
        String base = "{\"id\":\"1\",\"plan\":\"free\",\"beta\":true,\"company\":{\"id\":\"c1\"}}";
        String changes = "{\"plan\":\"pro\",\"country\":\"UA\",\"beta\":null,\"company\":{\"size\":null}}";
        GBContext context = contextWith(base);
        Options options = Options.builder().build();
        options.setGlobalAttributes(base);

        // When
        new GrowthBook(context).updateAttributes(changes);
        options.updateGlobalAttributes(changes);

        // Then
        assertEquals(options.getGlobalAttributes(), context.getAttributes());
    }

    private static GBContext contextWith(String attributesJson) {
        return GBContext.builder().attributesJson(attributesJson).build();
    }

    private static GBContext stickyContext(StickyBucketService service) {
        return GBContext.builder()
                .attributesJson("{\"id\":\"1\",\"plan\":\"free\"}")
                .featuresJson("{\"exp\":{\"defaultValue\":0,\"rules\":[{\"key\":\"e\",\"variations\":[0,1]}]}}")
                .stickyBucketService(service)
                .build();
    }

    private static JsonObject json(String json) {
        return GrowthBookJsonUtils.getInstance().gson.fromJson(json, JsonObject.class);
    }

    private static final class RecordingStickyBucketService extends InMemoryStickyBucketServiceImpl {
        private final List<Map<String, String>> requested = new ArrayList<>();

        private RecordingStickyBucketService() {
            super(new HashMap<>());
        }

        @Override
        public Map<String, StickyAssignmentsDocument> getAllAssignments(Map<String, String> attributes) {
            requested.add(new HashMap<>(attributes));
            return super.getAllAssignments(attributes);
        }
    }
}
