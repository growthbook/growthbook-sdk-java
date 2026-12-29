package growthbook.codegen;

import growthbook.codegen.constants.EnvVars;
import growthbook.codegen.constants.ExitCodes;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Full-pipeline tests: CLI arguments → WireMock-backed API → generated file.
 * No real network endpoint is contacted.
 */
class CliEndToEndTest {

    private static final String API_KEY = "test-token-123";

    private static final String PAGE_1 = "{"
            + "\"features\":["
            + "{\"id\":\"theme\",\"valueType\":\"string\",\"archived\":false,\"description\":\"Active color theme.\"},"
            + "{\"id\":\"max-qty\",\"valueType\":\"number\",\"archived\":false},"
            + "{\"id\":\"cfg\",\"valueType\":\"json\",\"archived\":false}"
            + "],"
            + "\"limit\":100,\"offset\":0,\"count\":3,\"total\":6,\"hasMore\":true,\"nextOffset\":3}";

    private static final String PAGE_2 = "{"
            + "\"features\":["
            + "{\"id\":\"new-home\",\"valueType\":\"boolean\",\"archived\":false},"
            + "{\"id\":\"old-banner\",\"valueType\":\"string\",\"archived\":true},"
            + "{\"id\":\"weird\",\"valueType\":\"uuid\",\"archived\":false}"
            + "],"
            + "\"limit\":100,\"offset\":3,\"count\":3,\"total\":6,\"hasMore\":false,\"nextOffset\":null}";

    private WireMockServer server;

    @TempDir
    Path outputDir;

    @BeforeEach
    void setUp() {
        server = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        server.start();
    }

    @AfterEach
    void tearDown() {
        if (server.isRunning()) {
            server.stop();
        }
    }

    private RunResult runCli(String... args) {
        return runCli(Collections.singletonMap(EnvVars.API_KEY, API_KEY), args);
    }

    private RunResult runCli(Map<String, String> env, String... args) {
        try {
            ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
            ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
            PrintStream out = new PrintStream(outBytes, true, "UTF-8");
            PrintStream err = new PrintStream(errBytes, true, "UTF-8");
            int exitCode = new Cli(env, out, err, millis -> { }).run(args);
            return new RunResult(exitCode,
                    new String(outBytes.toByteArray(), StandardCharsets.UTF_8),
                    new String(errBytes.toByteArray(), StandardCharsets.UTF_8));
        } catch (java.io.UnsupportedEncodingException e) {
            throw new AssertionError(e);
        }
    }

    /**
     * Runs up to the point where the features would be fetched: a token that cannot be sent as a header
     * stops the run after the host check and before any DNS lookup or request, so hosts other than
     * WireMock can be used.
     */
    private RunResult runCliWithoutFetching(String apiHost) {
        RunResult result = runCli(Collections.singletonMap(EnvVars.API_KEY, "test\ntoken"),
                "--api-host", apiHost,
                "--package", "com.example.flags",
                "--output", outputDir.toString());
        assertEquals(ExitCodes.ERROR, result.exitCode);
        assertTrue(result.err.contains("cannot be sent in an HTTP header"), result.err);
        return result;
    }

    private String[] defaultArgs(String... extra) {
        String[] base = {
                "--api-host", apiHost(),
                "--package", "com.example.flags",
                "--output", outputDir.toString(),
        };
        String[] args = new String[base.length + extra.length];
        System.arraycopy(base, 0, args, 0, base.length);
        System.arraycopy(extra, 0, args, base.length, extra.length);
        return args;
    }

    private Path generatedFile() {
        return outputDir.resolve("com").resolve("example").resolve("flags").resolve("Features.java");
    }

    private String apiHost() {
        return server.baseUrl() + "/";
    }

    /**
     * Answers successive requests to the features endpoint with {@code responses}, in order.
     */
    private void respondInSequence(ResponseDefinitionBuilder... responses) {
        for (int i = 0; i < responses.length; i++) {
            server.stubFor(get(urlPathEqualTo("/api/v1/features"))
                    .inScenario("responses")
                    .whenScenarioStateIs(i == 0 ? Scenario.STARTED : "response-" + i)
                    .willSetStateTo("response-" + (i + 1))
                    .willReturn(responses[i]));
        }
    }

    private void respondWithBothPages() {
        respondInSequence(okJson(PAGE_1), okJson(PAGE_2));
    }

    private int requestCount() {
        return server.getAllServeEvents().size();
    }

    @Test
    @DisplayName("Verify: a paginated API response generates exactly the golden file and reports counts")
    void generatesGoldenFileFromPaginatedApiResponse() throws Exception {
        // Given
        respondWithBothPages();

        // When
        RunResult result = runCli(defaultArgs());

        // Then
        assertEquals(ExitCodes.OK, result.exitCode, result.err);
        String written = new String(Files.readAllBytes(generatedFile()), StandardCharsets.UTF_8);
        assertEquals(TestResources.read("/expected/Features.java"), written);
        assertTrue(result.err.contains("weird"), "expected a warning about the skipped 'weird' feature");
        assertTrue(result.out.contains("5 constants, 1 features skipped"));
    }

    @Test
    @DisplayName("Verify: --check passes with exit 0 when the file matches the generated content")
    void checkPassesWhenFileIsUpToDate() throws Exception {
        // Given
        respondWithBothPages();
        Files.createDirectories(generatedFile().getParent());
        Files.write(generatedFile(),
                TestResources.read("/expected/Features.java").getBytes(StandardCharsets.UTF_8));

        // When
        RunResult result = runCli(defaultArgs("--check"));

        // Then
        assertEquals(ExitCodes.OK, result.exitCode, result.err);
        assertTrue(result.out.contains("up to date"));
    }

    @Test
    @DisplayName("Verify: --check reports drift with a unified diff and never modifies the file")
    void checkFailsWithUnifiedDiffWhenFileIsStale() throws Exception {
        // Given
        respondWithBothPages();
        Files.createDirectories(generatedFile().getParent());
        String stale = TestResources.read("/expected/Features.java")
                .replace("TypedKey.ofBoolean(\"new-home\")", "TypedKey.ofBoolean(\"new-hom\")");
        Files.write(generatedFile(), stale.getBytes(StandardCharsets.UTF_8));

        // When
        RunResult result = runCli(defaultArgs("--check"));

        // Then
        assertEquals(ExitCodes.DRIFT, result.exitCode);
        assertTrue(result.err.contains("out of date"));
        assertTrue(result.err.contains("+++ generated"));
        assertTrue(result.err.contains("@@ "), "expected a unified diff hunk header");
        assertTrue(result.err.contains("-    public static final TypedKey<Boolean> NEW_HOME = TypedKey.ofBoolean(\"new-hom\");"));
        assertTrue(result.err.contains("+    public static final TypedKey<Boolean> NEW_HOME = TypedKey.ofBoolean(\"new-home\");"));
        assertEquals(stale, new String(Files.readAllBytes(generatedFile()), StandardCharsets.UTF_8),
                "check must not modify the file");
    }

    @Test
    @DisplayName("Verify: --check fails with the drift exit code when the file does not exist yet")
    void checkFailsWhenFileIsMissing() {
        // Given
        respondWithBothPages();

        // When
        RunResult result = runCli(defaultArgs("--check"));

        // Then
        assertEquals(ExitCodes.DRIFT, result.exitCode);
        assertTrue(result.err.contains("does not exist"));
    }

    @Test
    @DisplayName("Verify: --check tolerates CRLF line endings from autocrlf checkouts")
    void checkToleratesCrlfLineEndings() throws Exception {
        // Given
        respondWithBothPages();
        Files.createDirectories(generatedFile().getParent());
        String crlf = TestResources.read("/expected/Features.java").replace("\n", "\r\n");
        Files.write(generatedFile(), crlf.getBytes(StandardCharsets.UTF_8));

        // When
        RunResult result = runCli(defaultArgs("--check"));

        // Then
        assertEquals(ExitCodes.OK, result.exitCode, result.err);
    }

    @Test
    @DisplayName("Verify: an authentication failure is reported without the token or a stack trace")
    void reportsAuthenticationFailureWithoutLeakingToken() {
        // Given
        respondInSequence(aResponse().withStatus(401).withBody("{\"message\":\"invalid token\"}"));

        // When
        RunResult result = runCli(defaultArgs());

        // Then
        assertEquals(ExitCodes.ERROR, result.exitCode);
        assertTrue(result.err.contains("Authentication failed"));
        assertFalse(result.err.contains(API_KEY), "token must never appear in output");
        assertFalse(result.err.contains("\tat "), "no stack trace expected");
    }

    @Test
    @DisplayName("Verify: an unreachable API is reported as a clear error without a stack trace")
    void reportsNetworkFailureWithoutStackTrace() throws Exception {
        // Given
        String[] args = defaultArgs();
        server.stop();

        // When
        RunResult result = runCli(args);

        // Then
        assertEquals(ExitCodes.ERROR, result.exitCode);
        assertTrue(result.err.contains("Failed to reach GrowthBook API"));
        assertFalse(result.err.contains("\tat "), "no stack trace expected");
    }

    @Test
    @DisplayName("Verify: transient server errors are retried before the run succeeds")
    void retriesTransientServerErrorsBeforeSucceeding() throws Exception {
        // Given
        respondInSequence(
                aResponse().withStatus(503).withHeader("Retry-After", "0"),
                okJson(PAGE_1),
                okJson(PAGE_2));

        // When
        RunResult result = runCli(defaultArgs());

        // Then
        assertEquals(ExitCodes.OK, result.exitCode, result.err);
        assertEquals(TestResources.read("/expected/Features.java"),
                new String(Files.readAllBytes(generatedFile()), StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("Verify: a missing API key env var fails before any network call")
    void failsWhenApiKeyEnvVarIsMissing() {
        // When
        RunResult result = runCli(Collections.emptyMap(), defaultArgs());

        // Then
        assertEquals(ExitCodes.ERROR, result.exitCode);
        assertTrue(result.err.contains(EnvVars.API_KEY));
    }

    @Test
    @DisplayName("Verify: missing required arguments fail with the option name and usage text")
    void failsWithUsageOnMissingRequiredArguments() {
        // When
        RunResult result = runCli("--output", outputDir.toString());

        // Then
        assertEquals(ExitCodes.ERROR, result.exitCode);
        assertTrue(result.err.contains("--package is required"));
        assertTrue(result.err.contains("Usage:"));
    }

    @Test
    @DisplayName("Verify: an unknown argument is rejected with the offending argument named")
    void rejectsUnknownArgument() {
        // When
        RunResult result = runCli(defaultArgs("--bogus"));

        // Then
        assertEquals(ExitCodes.ERROR, result.exitCode);
        assertTrue(result.err.contains("Unknown argument: --bogus"));
        assertTrue(result.err.contains("Usage:"));
    }

    @Test
    @DisplayName("Verify: an option without its value is rejected with the option named")
    void rejectsMissingValueForArgument() {
        // When
        RunResult result = runCli("--package");

        // Then
        assertEquals(ExitCodes.ERROR, result.exitCode);
        assertTrue(result.err.contains("Missing value for --package"));
    }

    @Test
    @DisplayName("Verify: a flag following an option missing its value is rejected, not consumed as the value")
    void rejectsFlagConsumedAsOptionValue() {
        // When
        RunResult result = runCli("--package", "com.example.flags", "--output", "--check");

        // Then
        assertEquals(ExitCodes.ERROR, result.exitCode);
        assertTrue(result.err.contains("Missing value for --output"));
        assertFalse(Files.exists(Paths.get("--check")), "nothing may be written to a directory named '--check'");
    }

    @Test
    @DisplayName("Verify: a package segment that is a Java keyword is rejected")
    void rejectsPackageSegmentThatIsJavaKeyword() {
        // When
        RunResult result = runCli("--package", "com.example.int", "--output", outputDir.toString());

        // Then
        assertEquals(ExitCodes.ERROR, result.exitCode);
        assertTrue(result.err.contains("Invalid package name: com.example.int"));
    }

    @Test
    @DisplayName("Verify: a class name that is a Java keyword is rejected")
    void rejectsClassNameThatIsJavaKeyword() {
        // When
        RunResult result = runCli("--package", "com.example.flags", "--output", outputDir.toString(),
                "--class-name", "enum");

        // Then
        assertEquals(ExitCodes.ERROR, result.exitCode);
        assertTrue(result.err.contains("Invalid class name: enum"));
    }

    @Test
    @DisplayName("Verify: a package name that is not a valid Java package is rejected")
    void rejectsInvalidPackageName() {
        // When
        RunResult result = runCli("--package", "com.1bad", "--output", outputDir.toString());

        // Then
        assertEquals(ExitCodes.ERROR, result.exitCode);
        assertTrue(result.err.contains("Invalid package name: com.1bad"));
    }

    @Test
    @DisplayName("Verify: a class name that is not a valid Java identifier is rejected")
    void rejectsInvalidClassName() {
        // When
        RunResult result = runCli("--package", "com.example.flags", "--output", outputDir.toString(),
                "--class-name", "1Features");

        // Then
        assertEquals(ExitCodes.ERROR, result.exitCode);
        assertTrue(result.err.contains("Invalid class name: 1Features"));
    }

    @Test
    @DisplayName("Verify: --help prints usage on stdout and exits 0")
    void printsUsageOnHelp() {
        // When
        RunResult result = runCli("--help");

        // Then
        assertEquals(ExitCodes.OK, result.exitCode);
        assertTrue(result.out.contains("Usage:"));
        assertTrue(result.err.isEmpty());
    }

    @Test
    @DisplayName("Verify: --version prints the tool name and version and exits 0")
    void printsVersion() {
        // When
        RunResult result = runCli("--version");

        // Then
        assertEquals(ExitCodes.OK, result.exitCode);
        assertTrue(result.out.contains("growthbook-codegen"));
    }

    @Test
    @DisplayName("Verify: --option=value syntax produces the same result as space-separated options")
    void supportsEqualsSyntaxForOptionValues() throws Exception {
        // Given
        respondWithBothPages();

        // When
        RunResult result = runCli(
                "--api-host=" + apiHost(),
                "--package=com.example.flags",
                "--output=" + outputDir);

        // Then
        assertEquals(ExitCodes.OK, result.exitCode, result.err);
        String written = new String(Files.readAllBytes(generatedFile()), StandardCharsets.UTF_8);
        assertEquals(TestResources.read("/expected/Features.java"), written);
    }

    @Test
    @DisplayName("Verify: --fail-on-skipped turns skipped features into an error and writes nothing")
    void failsWhenFeaturesAreSkippedAndFailOnSkippedIsSet() {
        // Given
        respondWithBothPages();

        // When
        RunResult result = runCli(defaultArgs("--fail-on-skipped"));

        // Then
        assertEquals(ExitCodes.ERROR, result.exitCode);
        assertTrue(result.err.contains("--fail-on-skipped"));
        assertFalse(Files.exists(generatedFile()), "must not write when failing on skipped features");
    }

    @Test
    @DisplayName("Verify: a plain-http non-loopback API host prints an insecure-transport warning")
    void warnsWhenApiHostIsPlainHttpOnNonLoopbackHost() {
        // When
        RunResult result = runCliWithoutFetching("http://api.internal.invalid");

        // Then
        assertTrue(result.err.contains("plain HTTP"), "expected an insecure-host warning");
    }

    @Test
    @DisplayName("Verify: a plain-http host that merely starts with 'localhost' still warns")
    void warnsWhenPlainHttpHostMerelyStartsWithLocalhost() {
        // When
        RunResult result = runCliWithoutFetching("http://localhost.internal.invalid");

        // Then
        assertTrue(result.err.contains("plain HTTP"),
                "a localhost lookalike is not loopback and must trigger the warning");
    }

    @Test
    @DisplayName("Verify: a plain-http loopback API host does not print the insecure-transport warning")
    void doesNotWarnForPlainHttpLoopbackHost() throws Exception {
        // Given
        respondWithBothPages();

        // When
        RunResult result = runCli(defaultArgs());

        // Then
        assertEquals(ExitCodes.OK, result.exitCode, result.err);
        assertFalse(result.err.contains("plain HTTP"), "loopback must not trigger the insecure-host warning");
    }

    @Test
    @DisplayName("Verify: an unparsable --api-host fails before any network call")
    void rejectsUnparsableApiHost() {
        // When
        RunResult result = runCli(
                "--api-host", "not a url",
                "--package", "com.example.flags",
                "--output", outputDir.toString());

        // Then
        assertEquals(ExitCodes.ERROR, result.exitCode);
        assertTrue(result.err.contains("Invalid API host"));
        assertEquals(0, requestCount(), "no request may be sent for an invalid host");
    }

    @Test
    @DisplayName("Verify: a target that cannot be written is reported with the file and the reason, without a stack trace")
    void reportsWhyTheTargetCannotBeWritten() throws Exception {
        // Given: a regular file where the package directory has to be
        respondWithBothPages();
        Files.write(outputDir.resolve("com"), new byte[0]);

        // When
        RunResult result = runCli(defaultArgs());

        // Then
        assertEquals(ExitCodes.ERROR, result.exitCode);
        assertTrue(result.err.contains("Cannot read or write " + generatedFile()), result.err);
        assertTrue(result.err.contains("Exception"), "expected the reason, not only a path: " + result.err);
        assertFalse(result.err.contains("\tat "), "no stack trace expected");
    }

    @Test
    @DisplayName("Verify: an --output that is not a valid path fails before any network call")
    void rejectsInvalidOutputPath() {
        // When
        RunResult result = runCli("--api-host", apiHost(), "--package", "com.example.flags", "--output", "bad\0path");

        // Then
        assertEquals(ExitCodes.ERROR, result.exitCode);
        assertTrue(result.err.contains("Invalid output directory"), result.err);
        assertEquals(0, requestCount());
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"--project=", "--output= ", "--class-name=", "--api-host="})
    @DisplayName("Verify: a blank value, such as from an unset CI variable, is rejected with the option named")
    void rejectsBlankOptionValue(String argument) {
        // When
        RunResult result = runCli(defaultArgs(argument));

        // Then
        assertEquals(ExitCodes.ERROR, result.exitCode);
        assertTrue(result.err.contains("Missing value for " + argument.substring(0, argument.indexOf('='))), result.err);
        assertEquals(0, requestCount());
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"_", "var", "yield", "record", "sealed", "permits"})
    @DisplayName("Verify: a class name that newer Java versions do not allow is rejected")
    void rejectsClassNameNotAllowedInNewerJava(String className) {
        // When
        RunResult result = runCli(defaultArgs("--class-name", className));

        // Then
        assertEquals(ExitCodes.ERROR, result.exitCode);
        assertTrue(result.err.contains("Invalid class name: " + className), result.err);
        assertEquals(0, requestCount());
    }

    @Test
    @DisplayName("Verify: a class name that clashes with a type used in the generated source is one clear error line")
    void reportsClashingClassName() {
        // Given
        respondWithBothPages();

        // When
        RunResult result = runCli(defaultArgs("--class-name", "List"));

        // Then
        assertEquals(ExitCodes.ERROR, result.exitCode);
        assertTrue(result.err.contains("Class name List conflicts"), result.err);
        assertFalse(result.err.contains("\tat "), "no stack trace expected");
    }

    @Test
    @DisplayName("Verify: null constructor arguments are rejected")
    void rejectsNullConstructorArguments() {
        // Given
        PrintStream stream = new PrintStream(new ByteArrayOutputStream());
        Map<String, String> env = Collections.emptyMap();

        // When & Then
        assertThrows(NullPointerException.class, () -> new Cli(null, stream, stream));
        assertThrows(NullPointerException.class, () -> new Cli(env, null, stream));
        assertThrows(NullPointerException.class, () -> new Cli(env, stream, null));
    }

    private static final class RunResult {
        final int exitCode;
        final String out;
        final String err;

        RunResult(int exitCode, String out, String err) {
            this.exitCode = exitCode;
            this.out = out;
            this.err = err;
        }
    }
}
