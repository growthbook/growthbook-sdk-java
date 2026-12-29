package growthbook.codegen;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import growthbook.codegen.constants.Messages;
import growthbook.codegen.exception.CodegenException;

/**
 * Parsed command-line options for the generator. Immutable, so safe to share between threads.
 */
public final class CliOptions {

    public static final String DEFAULT_CLASS_NAME = "Features";
    public static final String DEFAULT_API_HOST = "https://api.growthbook.io";

    public static final String OPTION_HELP = "--help";
    public static final String OPTION_CHECK = "--check";
    public static final String OPTION_OUTPUT = "--output";
    public static final String OPTION_VERSION = "--version";
    public static final String OPTION_PACKAGE = "--package";
    public static final String OPTION_PROJECT = "--project";
    public static final String OPTION_API_HOST = "--api-host";
    public static final String OPTION_CLASS_NAME = "--class-name";
    public static final String OPTION_FAIL_ON_SKIPPED = "--fail-on-skipped";

    private static final Pattern JAVA_IDENTIFIER = Pattern.compile("[A-Za-z_$][A-Za-z0-9_$]*");

    /** Java keywords, including {@code _} from Java 9, plus the {@code true}/{@code false}/{@code null} literals — identifier-shaped but not usable as identifiers. */
    private static final Set<String> RESERVED_WORDS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "_", "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const",
            "continue", "default", "do", "double", "else", "enum", "extends", "final", "finally", "float",
            "for", "goto", "if", "implements", "import", "instanceof", "int", "interface", "long", "native",
            "new", "package", "private", "protected", "public", "return", "short", "static", "strictfp",
            "super", "switch", "synchronized", "this", "throw", "throws", "transient", "try", "void",
            "volatile", "while", "true", "false", "null")));

    /** Names that Java versions after 8 do not allow for a class; a generated class must compile there too. */
    private static final Set<String> RESTRICTED_CLASS_NAMES = Collections.unmodifiableSet(new HashSet<>(
            Arrays.asList("var", "yield", "record", "sealed", "permits")));

    private final String apiHost;
    private final String project;
    private final String packageName;
    private final String className;
    private final String output;
    private final boolean check;
    private final boolean failOnSkipped;
    private final boolean help;
    private final boolean version;

    private CliOptions(ParsedArgs parsed) {
        this.apiHost = parsed.apiHost;
        this.project = parsed.project;
        this.packageName = parsed.packageName;
        this.className = parsed.className;
        this.output = parsed.output;
        this.check = parsed.check;
        this.failOnSkipped = parsed.failOnSkipped;
        this.help = parsed.help;
        this.version = parsed.version;
    }

    /**
     * @param args command-line arguments; neither the array nor its elements may be null
     * @return the validated options; with {@code --help} or {@code --version} the others may be unset
     * @throws CodegenException when an argument is unknown, incomplete or invalid
     */
    public static CliOptions parse(String[] args) {
        ParsedArgs parsed = new ParsedArgs();

        Iterator<String> remaining = expandInlineValues(args).iterator();
        while (remaining.hasNext()) {
            String arg = remaining.next();
            switch (arg) {
                case OPTION_API_HOST:
                    parsed.apiHost = requireValue(remaining, arg);
                    break;
                case OPTION_PROJECT:
                    parsed.project = requireValue(remaining, arg);
                    break;
                case OPTION_PACKAGE:
                    parsed.packageName = requireValue(remaining, arg);
                    break;
                case OPTION_CLASS_NAME:
                    parsed.className = requireValue(remaining, arg);
                    break;
                case OPTION_OUTPUT:
                    parsed.output = requireValue(remaining, arg);
                    break;
                case OPTION_CHECK:
                    parsed.check = true;
                    break;
                case OPTION_FAIL_ON_SKIPPED:
                    parsed.failOnSkipped = true;
                    break;
                case OPTION_HELP:
                    parsed.help = true;
                    break;
                case OPTION_VERSION:
                    parsed.version = true;
                    break;
                default:
                    throw new CodegenException(Messages.unknownArgument(arg));
            }
        }

        if (parsed.help || parsed.version) {
            return new CliOptions(parsed);
        }
        if (parsed.packageName == null) {
            throw new CodegenException(Messages.requiredOptionMissing(OPTION_PACKAGE));
        }
        if (parsed.output == null) {
            throw new CodegenException(Messages.requiredOptionMissing(OPTION_OUTPUT));
        }
        validatePackageName(parsed.packageName);
        validateOutputDirectory(parsed.output);
        if (!isUsableIdentifier(parsed.className) || RESTRICTED_CLASS_NAMES.contains(parsed.className)) {
            throw new CodegenException(Messages.invalidClassName(parsed.className));
        }
        return new CliOptions(parsed);
    }

    /** True when the segment is identifier-shaped and not a Java keyword or literal. */
    private static boolean isUsableIdentifier(String segment) {
        return JAVA_IDENTIFIER.matcher(segment).matches() && !RESERVED_WORDS.contains(segment);
    }

    /** Splits {@code --option=value} arguments so the parser only deals with the space-separated form. */
    private static List<String> expandInlineValues(String[] args) {
        List<String> expanded = new ArrayList<>(args.length);
        for (String arg : args) {
            int eq = arg.indexOf('=');
            if (arg.startsWith("--") && eq > 0) {
                expanded.add(arg.substring(0, eq));
                expanded.add(arg.substring(eq + 1));
            } else {
                expanded.add(arg);
            }
        }
        return expanded;
    }

    /**
     * A following {@code --flag} is another option, not a value — reject instead of silently consuming it.
     * A blank value usually comes from an unset variable in a CI script, so it is rejected as well.
     */
    private static String requireValue(Iterator<String> remaining, String arg) {
        if (!remaining.hasNext()) {
            throw new CodegenException(Messages.missingValueForArgument(arg));
        }
        String value = remaining.next();
        if (value.startsWith("--") || value.trim().isEmpty()) {
            throw new CodegenException(Messages.missingValueForArgument(arg));
        }
        return value;
    }

    private static void validateOutputDirectory(String output) {
        try {
            Paths.get(output);
        } catch (InvalidPathException e) {
            throw new CodegenException(Messages.invalidOutputDirectory(output));
        }
    }

    private static void validatePackageName(String packageName) {
        for (String segment : packageName.split("\\.", -1)) {
            if (!isUsableIdentifier(segment)) {
                throw new CodegenException(Messages.invalidPackageName(packageName));
            }
        }
    }

    public String getApiHost() {
        return apiHost;
    }

    public String getProject() {
        return project;
    }

    public String getPackageName() {
        return packageName;
    }

    public String getClassName() {
        return className;
    }

    public boolean isCheck() {
        return check;
    }

    public boolean isFailOnSkipped() {
        return failOnSkipped;
    }

    public boolean isHelp() {
        return help;
    }

    public boolean isVersion() {
        return version;
    }

    public Path resolveOutputFile() {
        Path path = Paths.get(output);
        for (String segment : packageName.split("\\.")) {
            path = path.resolve(segment);
        }
        return path.resolve(className + ".java");
    }

    /** Mutable accumulator for {@link #parse}; {@code CliOptions} itself stays immutable. */
    private static final class ParsedArgs {
        String apiHost = DEFAULT_API_HOST;
        String project;
        String packageName;
        String className = DEFAULT_CLASS_NAME;
        String output;
        boolean check;
        boolean failOnSkipped;
        boolean help;
        boolean version;
    }
}
