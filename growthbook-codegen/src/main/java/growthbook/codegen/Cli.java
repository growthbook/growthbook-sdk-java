package growthbook.codegen;

import growthbook.codegen.constants.EnvVars;
import growthbook.codegen.constants.ExitCodes;
import growthbook.codegen.constants.Messages;
import growthbook.codegen.exception.CodegenException;
import growthbook.codegen.model.FeatureDefinition;
import growthbook.codegen.output.CheckAgainstFile;
import growthbook.codegen.output.OutputHandler;
import growthbook.codegen.output.WriteToFile;
import growthbook.codegen.render.RenderResult;
import growthbook.codegen.render.SourceRenderer;
import growthbook.codegen.source.FeatureDefinitionSource;
import growthbook.codegen.source.GrowthBookApiSource;
import growthbook.codegen.source.Sleeper;
import okhttp3.HttpUrl;

import java.io.IOException;
import java.io.PrintStream;
import java.util.Map;
import java.util.Objects;

/**
 * Composition root: parses arguments, wires the pipeline
 * (source → renderer → output handler) and translates failures to exit codes.
 * Holds no business logic. Talks to the user via stdout/stderr by design —
 * this is a CLI, not a library.
 *
 * <p>Meant for one run on one thread; keeps no state between runs.
 */
public final class Cli {

    private final Map<String, String> environment;
    private final PrintStream out;
    private final PrintStream err;
    private final Sleeper sleeper;

    /**
     * @param environment environment variables to read the API token from; must not be null
     * @param out         receives results; must not be null
     * @param err         receives warnings, errors and the drift report; must not be null
     */
    public Cli(Map<String, String> environment, PrintStream out, PrintStream err) {
        this(environment, out, err, Sleeper.SYSTEM);
    }

    /** Wiring constructor: tests inject a no-op {@link Sleeper} so retries take no real time. */
    Cli(Map<String, String> environment, PrintStream out, PrintStream err, Sleeper sleeper) {
        this.environment = Objects.requireNonNull(environment, "environment must not be null");
        this.out = Objects.requireNonNull(out, "out must not be null");
        this.err = Objects.requireNonNull(err, "err must not be null");
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper must not be null");
    }

    public static void main(String[] args) {
        int exitCode = new Cli(System.getenv(), System.out, System.err).run(args);
        if (exitCode != ExitCodes.OK) {
            System.exit(exitCode);
        }
    }

    /**
     * Runs the generator. Failures are printed to {@code err}, never thrown.
     *
     * @param args command-line arguments; must not be null
     * @return the process exit code, see {@link ExitCodes}
     */
    public int run(String[] args) {
        CliOptions options;
        try {
            options = CliOptions.parse(args);
        } catch (CodegenException e) {
            int exitCode = error(e.getMessage());
            err.println();
            err.println(Messages.usage());
            return exitCode;
        }

        if (options.isHelp()) {
            out.println(Messages.usage());
            return ExitCodes.OK;
        }
        if (options.isVersion()) {
            out.println(Messages.version(implementationVersion()));
            return ExitCodes.OK;
        }

        String apiKey = environment.get(EnvVars.API_KEY);
        if (apiKey == null || apiKey.trim().isEmpty()) {
            return error(Messages.envVarNotSet(EnvVars.API_KEY));
        }
        HttpUrl apiHost = HttpUrl.parse(options.getApiHost());
        if (apiHost == null) {
            return error(Messages.invalidApiHost(options.getApiHost()));
        }
        if (isInsecureApiHost(apiHost)) {
            err.println(Messages.insecureApiHost(options.getApiHost()));
        }

        try {
            FeatureDefinitionSource source =
                    new GrowthBookApiSource(apiHost, apiKey, options.getProject(), sleeper);
            OutputHandler outputHandler = options.isCheck()
                    ? new CheckAgainstFile(out, err)
                    : new WriteToFile(out);
            return generate(source, outputHandler, options);
        } catch (CodegenException e) {
            return error(e.getMessage());
        } catch (IOException e) {
            return error(Messages.fileAccessFailed(options.resolveOutputFile(), e));
        }
    }

    private int generate(FeatureDefinitionSource source, OutputHandler outputHandler, CliOptions options)
            throws IOException {
        RenderResult result = new SourceRenderer()
                .render(options.getPackageName(), options.getClassName(), source.fetchFeatures());
        for (FeatureDefinition skipped : result.getSkippedFeatures()) {
            err.println(Messages.skippingUnsupportedFeature(skipped.getKey(), skipped.getValueType()));
        }
        if (options.isFailOnSkipped() && !result.getSkippedFeatures().isEmpty()) {
            return error(Messages.skippedFeaturesNotAllowed(result.getSkippedFeatures().size()));
        }
        return outputHandler.handle(options.resolveOutputFile(), result);
    }

    private int error(String message) {
        err.println(Messages.error(message));
        return ExitCodes.ERROR;
    }

    private static String implementationVersion() {
        String version = Cli.class.getPackage() != null
                ? Cli.class.getPackage().getImplementationVersion()
                : null;
        return version != null ? version : "development";
    }

    /**
     * True for plain-http hosts other than loopback: the Bearer token would travel
     * unencrypted. Loopback is matched exactly, so hosts like {@code localhost.evil.example}
     * still trigger the warning.
     */
    private static boolean isInsecureApiHost(HttpUrl apiHost) {
        if (!"http".equals(apiHost.scheme())) {
            return false;
        }
        String host = apiHost.host();
        return !("localhost".equals(host) || "::1".equals(host) || host.matches("127(\\.\\d{1,3}){3}"));
    }
}
