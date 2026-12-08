package growthbook.sdk.java.evaluators.internal;

import javax.annotation.Nullable;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.net.IDN;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A URL parsed the way the <a href="https://url.spec.whatwg.org/">WHATWG URL Standard</a> parses it,
 * so that URL targeting sees the same {@code href}, {@code origin}, {@code host}, {@code pathname},
 * {@code hash} and search parameters as the JS SDK, which uses the browser {@code URL} class.
 *
 * <p>Covers what targeting compares: scheme-relative and relative references, credentials,
 * percent-encoding, dot segments, IPv4 and IPv6 hosts, and default ports. Not modelled: Windows
 * drive letters in {@code file:} URLs, and the UTS #46 mapping of internationalised domain names,
 * which is approximated with {@link IDN#toASCII(String, int)}. Immutable and thread-safe.
 */
final class WhatwgUrl {

    private static final Pattern SCHEME = Pattern.compile("^([a-zA-Z][a-zA-Z0-9+.\\-]*):(.*)$", Pattern.DOTALL);
    private static final Map<String, String> SPECIAL_SCHEME_PORTS;
    private static final Set<Character> FORBIDDEN_HOST = new HashSet<>(Arrays.asList(
            '\u0000', '\t', '\n', '\r', ' ', '#', '/', ':', '<', '>', '?', '@', '[', '\\', ']', '^', '|'));

    private static final String FRAGMENT_SET = " \"<>`";
    private static final String QUERY_SET = " \"#<>";
    private static final String SPECIAL_QUERY_SET = QUERY_SET + "'";
    private static final String PATH_SET = QUERY_SET + "?^`{}";
    private static final String USERINFO_SET = PATH_SET + "/:;=@[\\]|";

    static {
        Map<String, String> ports = new HashMap<>();
        ports.put("ftp", "21");
        ports.put("file", null);
        ports.put("http", "80");
        ports.put("https", "443");
        ports.put("ws", "80");
        ports.put("wss", "443");
        SPECIAL_SCHEME_PORTS = Collections.unmodifiableMap(ports);
    }

    private final String scheme;
    private final String username;
    private final String password;
    @Nullable
    private final String hostname;
    @Nullable
    private final String port;
    private final String path;
    @Nullable
    private final String query;
    @Nullable
    private final String fragment;

    private WhatwgUrl(String scheme, String username, String password, @Nullable String hostname,
                      @Nullable String port, String path, @Nullable String query, @Nullable String fragment) {
        this.scheme = scheme;
        this.username = username;
        this.password = password;
        this.hostname = hostname;
        this.port = port;
        this.path = path;
        this.query = query;
        this.fragment = fragment;
    }

    /**
     * Parses {@code input}, resolving it against {@code base} when it is relative.
     *
     * @param input the URL or relative reference
     * @param base  the base URL, or null to accept absolute URLs only
     * @return the parsed URL, or null where {@code new URL(input, base)} would throw
     */
    @Nullable
    static WhatwgUrl parse(String input, @Nullable WhatwgUrl base) {
        String trimmed = stripControlsAndSpaces(input).replaceAll("[\t\n\r]", "");
        Matcher scheme = SCHEME.matcher(trimmed);
        if (scheme.matches()) {
            String name = scheme.group(1).toLowerCase(Locale.ROOT);
            String rest = scheme.group(2);
            if (!isSpecial(name)) {
                return parseNonSpecial(name, rest);
            }
            if ("file".equals(name)) {
                return rest.length() >= 2 && isSlash(rest.charAt(0), true) && isSlash(rest.charAt(1), true)
                        ? parseAuthority(name, rest.substring(2))
                        : withPathQueryAndFragment(name, "", "", "", null, rest, true);
            }
            if (base != null && base.scheme.equals(name)) {
                return parseRelative(rest, base);
            }
            return parseAuthority(name, stripLeadingSlashes(rest, true));
        }
        if (base == null || !isSpecial(base.scheme)) {
            return null;
        }
        return parseRelative(trimmed, base);
    }

    /** The serialized URL, as {@code URL.href}. */
    String href() {
        StringBuilder href = new StringBuilder(scheme).append(':');
        if (hostname != null) {
            href.append("//");
            if (!username.isEmpty() || !password.isEmpty()) {
                href.append(username);
                if (!password.isEmpty()) {
                    href.append(':').append(password);
                }
                href.append('@');
            }
            href.append(host());
        }
        href.append(path);
        if (query != null) {
            href.append('?').append(query);
        }
        if (fragment != null) {
            href.append('#').append(fragment);
        }
        return href.toString();
    }

    /** As {@code URL.origin}: {@code "null"} for {@code file:} and non-special schemes. */
    String origin() {
        if (!isSpecial(scheme) || "file".equals(scheme)) {
            return "null";
        }
        return scheme + "://" + host();
    }

    /** As {@code URL.host}: hostname plus a non-default port. */
    String host() {
        if (hostname == null) {
            return "";
        }
        return port == null ? hostname : hostname + ":" + port;
    }

    /** As {@code URL.pathname}. */
    String pathname() {
        return path;
    }

    /** As {@code URL.hash}: empty when there is no fragment or it is empty, otherwise with {@code #}. */
    String hash() {
        return fragment == null || fragment.isEmpty() ? "" : "#" + fragment;
    }

    /** As {@code URL.searchParams}: decoded name and value pairs, in order. */
    List<String[]> searchParams() {
        List<String[]> params = new ArrayList<>();
        if (query == null) {
            return params;
        }
        for (String pair : query.split("&", -1)) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String name = eq >= 0 ? pair.substring(0, eq) : pair;
            String value = eq >= 0 ? pair.substring(eq + 1) : "";
            params.add(new String[]{formDecode(name), formDecode(value)});
        }
        return params;
    }

    /** As {@code URL.searchParams.get(name)}: the first value, or null when absent. */
    @Nullable
    String firstSearchParam(String name) {
        for (String[] param : searchParams()) {
            if (param[0].equals(name)) {
                return param[1];
            }
        }
        return null;
    }

    /** As {@code URL.searchParams.has(name)}. */
    boolean hasSearchParam(String name) {
        return firstSearchParam(name) != null;
    }

    /**
     * The {@code href} this URL gets after its search parameters are replaced by {@code params}, as
     * when {@code URL.searchParams} is modified: the query is re-serialized as
     * {@code application/x-www-form-urlencoded}, and dropped when there are no parameters.
     */
    String hrefWithSearchParams(List<String[]> params) {
        StringBuilder serialized = new StringBuilder();
        for (String[] param : params) {
            if (serialized.length() > 0) {
                serialized.append('&');
            }
            serialized.append(formEncode(param[0])).append('=').append(formEncode(param[1]));
        }
        String newQuery = serialized.length() == 0 ? null : serialized.toString();
        return new WhatwgUrl(scheme, username, password, hostname, port, path, newQuery, fragment).href();
    }

    private static String formEncode(String input) {
        StringBuilder out = new StringBuilder(input.length());
        for (byte b : input.getBytes(StandardCharsets.UTF_8)) {
            char c = (char) (b & 0xFF);
            if (c == ' ') {
                out.append('+');
            } else if (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9'
                    || c == '*' || c == '-' || c == '.' || c == '_') {
                out.append(c);
            } else {
                out.append('%').append(String.format(Locale.ROOT, "%02X", b & 0xFF));
            }
        }
        return out.toString();
    }

    private static boolean isSpecial(String scheme) {
        return SPECIAL_SCHEME_PORTS.containsKey(scheme);
    }

    @Nullable
    private static WhatwgUrl parseRelative(String input, WhatwgUrl base) {
        if (startsWithSlash(input, true) && input.length() > 1 && isSlash(input.charAt(1), true)) {
            return parseAuthority(base.scheme, stripLeadingSlashes(input, true));
        }
        String path;
        String rest;
        if (startsWithSlash(input, true)) {
            path = "";
            rest = input;
        } else if (input.isEmpty() || input.charAt(0) == '?' || input.charAt(0) == '#') {
            int fragmentStart = input.indexOf('#');
            String query = input.startsWith("?")
                    ? encode(fragmentStart >= 0 ? input.substring(1, fragmentStart) : input.substring(1), SPECIAL_QUERY_SET)
                    : base.query;
            String fragment = fragmentStart >= 0 ? encode(input.substring(fragmentStart + 1), FRAGMENT_SET) : null;
            return new WhatwgUrl(base.scheme, base.username, base.password, base.hostname, base.port,
                    base.path, query, fragment);
        } else {
            path = base.path.substring(0, base.path.lastIndexOf('/') + 1);
            rest = input;
        }
        return withPathQueryAndFragment(base.scheme, base.username, base.password, base.hostname, base.port,
                path + rest, true);
    }

    @Nullable
    private static WhatwgUrl parseNonSpecial(String scheme, String rest) {
        if (rest.startsWith("//")) {
            return parseAuthority(scheme, rest.substring(2));
        }
        if (rest.startsWith("/")) {
            return withPathQueryAndFragment(scheme, "", "", null, null, rest, false);
        }
        int end = indexOfAny(rest, "?#", 0);
        String opaquePath = encode(end >= 0 ? rest.substring(0, end) : rest, "");
        return withQueryAndFragment(scheme, "", "", null, null, opaquePath, end >= 0 ? rest.substring(end) : "", false);
    }

    @Nullable
    private static WhatwgUrl parseAuthority(String scheme, String input) {
        boolean special = isSpecial(scheme);
        int end = indexOfAny(input, special ? "/\\?#" : "/?#", 0);
        String authority = end >= 0 ? input.substring(0, end) : input;
        String rest = end >= 0 ? input.substring(end) : "";

        String username = "";
        String password = "";
        int at = authority.lastIndexOf('@');
        if (at >= 0) {
            String credentials = authority.substring(0, at);
            int colon = credentials.indexOf(':');
            username = encode(colon >= 0 ? credentials.substring(0, colon) : credentials, USERINFO_SET);
            password = colon >= 0 ? encode(credentials.substring(colon + 1), USERINFO_SET) : "";
            authority = authority.substring(at + 1);
        }

        int portStart = portSeparator(authority);
        String rawHost = portStart >= 0 ? authority.substring(0, portStart) : authority;
        String port = null;
        if (portStart >= 0) {
            String rawPort = authority.substring(portStart + 1);
            if (!rawPort.matches("\\d*")) {
                return null;
            }
            if (!rawPort.isEmpty()) {
                BigInteger value = new BigInteger(rawPort);
                if (value.compareTo(BigInteger.valueOf(65535)) > 0) {
                    return null;
                }
                port = value.toString();
                if (port.equals(SPECIAL_SCHEME_PORTS.get(scheme))) {
                    port = null;
                }
            }
        }

        String hostname;
        if (rawHost.isEmpty()) {
            if (special && !"file".equals(scheme) || at >= 0 || port != null) {
                return null;
            }
            hostname = "";
        } else {
            hostname = special ? parseDomain(rawHost) : parseOpaqueHost(rawHost);
            if (hostname == null) {
                return null;
            }
            if ("file".equals(scheme) && "localhost".equals(hostname)) {
                hostname = "";
            }
        }
        return withPathQueryAndFragment(scheme, username, password, hostname, port, rest, special);
    }

    @Nullable
    private static WhatwgUrl withPathQueryAndFragment(String scheme, String username, String password,
                                                      @Nullable String hostname, @Nullable String port,
                                                      String input, boolean special) {
        int end = indexOfAny(input, "?#", 0);
        String rawPath = end >= 0 ? input.substring(0, end) : input;
        String path = normalizePath(rawPath, special, hostname != null);
        return withQueryAndFragment(scheme, username, password, hostname, port, path,
                end >= 0 ? input.substring(end) : "", special);
    }

    private static WhatwgUrl withQueryAndFragment(String scheme, String username, String password,
                                                  @Nullable String hostname, @Nullable String port,
                                                  String path, String rest, boolean special) {
        String query = null;
        String fragment = null;
        int fragmentStart = rest.indexOf('#');
        String beforeFragment = fragmentStart >= 0 ? rest.substring(0, fragmentStart) : rest;
        if (beforeFragment.startsWith("?")) {
            query = encode(beforeFragment.substring(1), special ? SPECIAL_QUERY_SET : QUERY_SET);
        }
        if (fragmentStart >= 0) {
            fragment = encode(rest.substring(fragmentStart + 1), FRAGMENT_SET);
        }
        return new WhatwgUrl(scheme, username, password, hostname, port, path, query, fragment);
    }

    /** Resolves dot segments and percent-encodes each segment, as the path state does. */
    private static String normalizePath(String rawPath, boolean special, boolean hasHost) {
        if (rawPath.isEmpty()) {
            return special ? "/" : "";
        }
        String body = startsWithSlash(rawPath, special) ? rawPath.substring(1) : rawPath;
        String[] segments = body.split(special ? "[/\\\\]" : "/", -1);
        List<String> output = new ArrayList<>();
        for (int i = 0; i < segments.length; i++) {
            String segment = segments[i];
            boolean last = i == segments.length - 1;
            if (isDoubleDot(segment)) {
                if (!output.isEmpty()) {
                    output.remove(output.size() - 1);
                }
                if (last) {
                    output.add("");
                }
            } else if (isSingleDot(segment)) {
                if (last) {
                    output.add("");
                }
            } else {
                output.add(encode(segment, PATH_SET));
            }
        }
        StringBuilder path = new StringBuilder();
        for (String segment : output) {
            path.append('/').append(segment);
        }
        return path.length() == 0 && (special || hasHost) ? "/" : path.toString();
    }

    private static boolean isSingleDot(String segment) {
        return ".".equals(segment) || "%2e".equalsIgnoreCase(segment);
    }

    private static boolean isDoubleDot(String segment) {
        String lower = segment.toLowerCase(Locale.ROOT);
        return "..".equals(lower) || ".%2e".equals(lower) || "%2e.".equals(lower) || "%2e%2e".equals(lower);
    }

    @Nullable
    private static String parseDomain(String input) {
        if (input.startsWith("[")) {
            if (!input.endsWith("]")) {
                return null;
            }
            String ipv6 = Ipv6.parseAndSerialize(input.substring(1, input.length() - 1));
            return ipv6 == null ? null : "[" + ipv6 + "]";
        }
        String domain = new String(percentDecode(input), StandardCharsets.UTF_8);
        if (!isAscii(domain)) {
            try {
                domain = IDN.toASCII(domain, IDN.ALLOW_UNASSIGNED);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
        domain = domain.toLowerCase(Locale.ROOT);
        if (domain.isEmpty()) {
            return null;
        }
        for (int i = 0; i < domain.length(); i++) {
            char c = domain.charAt(i);
            if (FORBIDDEN_HOST.contains(c) || c <= 0x1F || c == '%' || c == 0x7F) {
                return null;
            }
        }
        return Ipv4.endsInNumber(domain) ? Ipv4.parseAndSerialize(domain) : domain;
    }

    @Nullable
    private static String parseOpaqueHost(String input) {
        if (input.startsWith("[")) {
            if (!input.endsWith("]")) {
                return null;
            }
            String ipv6 = Ipv6.parseAndSerialize(input.substring(1, input.length() - 1));
            return ipv6 == null ? null : "[" + ipv6 + "]";
        }
        for (int i = 0; i < input.length(); i++) {
            if (FORBIDDEN_HOST.contains(input.charAt(i))) {
                return null;
            }
        }
        return encode(input, "");
    }

    /** Index of the {@code :} that starts the port, ignoring colons inside an IPv6 literal. */
    private static int portSeparator(String authority) {
        boolean inBrackets = false;
        for (int i = 0; i < authority.length(); i++) {
            char c = authority.charAt(i);
            if (c == '[') {
                inBrackets = true;
            } else if (c == ']') {
                inBrackets = false;
            } else if (c == ':' && !inBrackets) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Percent-encodes as UTF-8 every C0 control, DEL, non-ASCII character and character in
     * {@code extra}. Existing {@code %} escapes are kept as they are.
     */
    private static String encode(String input, String extra) {
        StringBuilder out = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); ) {
            int codePoint = input.codePointAt(i);
            int length = Character.charCount(codePoint);
            if (codePoint > 0x1F && codePoint < 0x7F && extra.indexOf(codePoint) < 0) {
                out.append((char) codePoint);
            } else {
                for (byte b : input.substring(i, i + length).getBytes(StandardCharsets.UTF_8)) {
                    out.append('%').append(String.format(Locale.ROOT, "%02X", b & 0xFF));
                }
            }
            i += length;
        }
        return out.toString();
    }

    /** Decodes {@code %XX} escapes to bytes; a malformed escape is kept literally. */
    private static byte[] percentDecode(String input) {
        byte[] bytes = input.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream(bytes.length);
        for (int i = 0; i < bytes.length; i++) {
            if (bytes[i] == '%' && i + 2 < bytes.length
                    && Character.digit(bytes[i + 1], 16) >= 0 && Character.digit(bytes[i + 2], 16) >= 0) {
                out.write(Character.digit(bytes[i + 1], 16) * 16 + Character.digit(bytes[i + 2], 16));
                i += 2;
            } else {
                out.write(bytes[i]);
            }
        }
        return out.toByteArray();
    }

    /** Decodes one {@code application/x-www-form-urlencoded} name or value. */
    private static String formDecode(String input) {
        return new String(percentDecode(input.replace('+', ' ')), StandardCharsets.UTF_8);
    }

    private static String stripControlsAndSpaces(String input) {
        int start = 0;
        int end = input.length();
        while (start < end && input.charAt(start) <= ' ') {
            start++;
        }
        while (end > start && input.charAt(end - 1) <= ' ') {
            end--;
        }
        return input.substring(start, end);
    }

    private static String stripLeadingSlashes(String input, boolean special) {
        int i = 0;
        while (i < input.length() && isSlash(input.charAt(i), special)) {
            i++;
        }
        return input.substring(i);
    }

    private static boolean startsWithSlash(String input, boolean special) {
        return !input.isEmpty() && isSlash(input.charAt(0), special);
    }

    private static boolean isSlash(char c, boolean special) {
        return c == '/' || special && c == '\\';
    }

    private static int indexOfAny(String input, String chars, int from) {
        for (int i = from; i < input.length(); i++) {
            if (chars.indexOf(input.charAt(i)) >= 0) {
                return i;
            }
        }
        return -1;
    }

    private static boolean isAscii(String input) {
        for (int i = 0; i < input.length(); i++) {
            if (input.charAt(i) > 0x7F) {
                return false;
            }
        }
        return true;
    }

    /** The IPv4 parser and serializer of the URL Standard. */
    private static final class Ipv4 {
        private static final BigInteger BYTE = BigInteger.valueOf(256);

        static boolean endsInNumber(String domain) {
            List<String> labels = labels(domain);
            if (labels.isEmpty()) {
                return false;
            }
            String last = labels.get(labels.size() - 1);
            if (!last.isEmpty() && last.matches("\\d+")) {
                return true;
            }
            return last.matches("0[xX][0-9a-fA-F]*");
        }

        @Nullable
        static String parseAndSerialize(String domain) {
            List<String> labels = labels(domain);
            if (labels.size() > 4) {
                return null;
            }
            List<BigInteger> numbers = new ArrayList<>();
            for (String label : labels) {
                BigInteger number = parseNumber(label);
                if (number == null) {
                    return null;
                }
                numbers.add(number);
            }
            for (int i = 0; i < numbers.size() - 1; i++) {
                if (numbers.get(i).compareTo(BigInteger.valueOf(255)) > 0) {
                    return null;
                }
            }
            BigInteger last = numbers.get(numbers.size() - 1);
            if (last.compareTo(BYTE.pow(5 - numbers.size())) >= 0) {
                return null;
            }
            long address = last.longValue();
            for (int i = 0; i < numbers.size() - 1; i++) {
                address += numbers.get(i).longValue() << (8 * (3 - i));
            }
            return ((address >> 24) & 0xFF) + "." + ((address >> 16) & 0xFF) + "."
                    + ((address >> 8) & 0xFF) + "." + (address & 0xFF);
        }

        private static List<String> labels(String domain) {
            List<String> labels = new ArrayList<>(Arrays.asList(domain.split("\\.", -1)));
            if (labels.size() > 1 && labels.get(labels.size() - 1).isEmpty()) {
                labels.remove(labels.size() - 1);
            }
            return labels;
        }

        @Nullable
        private static BigInteger parseNumber(String label) {
            if (label.isEmpty()) {
                return null;
            }
            String digits = label;
            int radix = 10;
            if (digits.length() >= 2 && (digits.startsWith("0x") || digits.startsWith("0X"))) {
                digits = digits.substring(2);
                radix = 16;
            } else if (digits.length() >= 2 && digits.startsWith("0")) {
                digits = digits.substring(1);
                radix = 8;
            }
            if (digits.isEmpty()) {
                return BigInteger.ZERO;
            }
            for (int i = 0; i < digits.length(); i++) {
                char c = digits.charAt(i);
                if (c > 0x7F || Character.digit(c, radix) < 0) {
                    return null;
                }
            }
            return new BigInteger(digits, radix);
        }
    }

    /** The IPv6 parser and serializer of the URL Standard. */
    private static final class Ipv6 {

        @Nullable
        static String parseAndSerialize(String input) {
            int[] address = parse(input);
            return address == null ? null : serialize(address);
        }

        @Nullable
        private static int[] parse(String input) {
            int[] address = new int[8];
            int pieceIndex = 0;
            int compress = -1;
            int pointer = 0;
            int length = input.length();
            if (pointer < length && input.charAt(pointer) == ':') {
                if (pointer + 1 >= length || input.charAt(pointer + 1) != ':') {
                    return null;
                }
                pointer += 2;
                pieceIndex++;
                compress = pieceIndex;
            }
            while (pointer < length) {
                if (pieceIndex == 8) {
                    return null;
                }
                if (input.charAt(pointer) == ':') {
                    if (compress != -1) {
                        return null;
                    }
                    pointer++;
                    pieceIndex++;
                    compress = pieceIndex;
                    continue;
                }
                int value = 0;
                int digits = 0;
                while (digits < 4 && pointer < length && Character.digit(input.charAt(pointer), 16) >= 0) {
                    value = value * 16 + Character.digit(input.charAt(pointer), 16);
                    pointer++;
                    digits++;
                }
                if (pointer < length && input.charAt(pointer) == '.') {
                    if (digits == 0 || pieceIndex > 6) {
                        return null;
                    }
                    pointer -= digits;
                    int numbersSeen = 0;
                    while (pointer < length) {
                        int ipv4Piece = -1;
                        if (numbersSeen > 0) {
                            if (input.charAt(pointer) == '.' && numbersSeen < 4) {
                                pointer++;
                            } else {
                                return null;
                            }
                        }
                        if (pointer >= length || input.charAt(pointer) < '0' || input.charAt(pointer) > '9') {
                            return null;
                        }
                        while (pointer < length && input.charAt(pointer) >= '0' && input.charAt(pointer) <= '9') {
                            int number = input.charAt(pointer) - '0';
                            if (ipv4Piece == -1) {
                                ipv4Piece = number;
                            } else if (ipv4Piece == 0) {
                                return null;
                            } else {
                                ipv4Piece = ipv4Piece * 10 + number;
                            }
                            if (ipv4Piece > 255) {
                                return null;
                            }
                            pointer++;
                        }
                        address[pieceIndex] = address[pieceIndex] * 0x100 + ipv4Piece;
                        numbersSeen++;
                        if (numbersSeen == 2 || numbersSeen == 4) {
                            pieceIndex++;
                        }
                    }
                    if (numbersSeen != 4) {
                        return null;
                    }
                    break;
                } else if (pointer < length && input.charAt(pointer) == ':') {
                    pointer++;
                    if (pointer >= length) {
                        return null;
                    }
                } else if (pointer < length) {
                    return null;
                }
                address[pieceIndex] = value;
                pieceIndex++;
            }
            if (compress != -1) {
                int swaps = pieceIndex - compress;
                pieceIndex = 7;
                while (pieceIndex != 0 && swaps > 0) {
                    int swap = address[pieceIndex];
                    address[pieceIndex] = address[compress + swaps - 1];
                    address[compress + swaps - 1] = swap;
                    pieceIndex--;
                    swaps--;
                }
            } else if (pieceIndex != 8) {
                return null;
            }
            return address;
        }

        private static String serialize(int[] address) {
            int compress = -1;
            int longest = 1;
            for (int i = 0; i < 8; ) {
                int run = 0;
                while (i + run < 8 && address[i + run] == 0) {
                    run++;
                }
                if (run > longest) {
                    longest = run;
                    compress = i;
                }
                i += Math.max(run, 1);
            }
            StringBuilder out = new StringBuilder();
            boolean ignoreZero = false;
            for (int i = 0; i < 8; i++) {
                if (ignoreZero && address[i] == 0) {
                    continue;
                }
                ignoreZero = false;
                if (compress == i) {
                    out.append(i == 0 ? "::" : ":");
                    ignoreZero = true;
                    continue;
                }
                out.append(Integer.toHexString(address[i]));
                if (i != 7) {
                    out.append(':');
                }
            }
            return out.toString();
        }
    }
}
