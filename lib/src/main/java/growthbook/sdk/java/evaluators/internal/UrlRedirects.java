package growthbook.sdk.java.evaluators.internal;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import growthbook.sdk.java.model.Experiment;
import growthbook.sdk.java.model.ExperimentResult;
import growthbook.sdk.java.util.GrowthBookJsonUtils;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.util.List;
import java.util.function.Function;

/**
 * <b>INTERNAL</b>: not part of the supported API; may change without notice.
 *
 * <p>URL-redirect experiments, ported from the JS SDK's auto-experiment redirect flow
 * ({@code _runAutoExperiment} and {@code _isAutoExperimentBlockedByContext} in {@code GrowthBook.ts},
 * {@code mergeQueryStrings} and {@code getAutoExperimentChangeType} in {@code util.ts}). It computes
 * the redirect URL only; navigating there is up to the caller. Stateless and thread-safe.
 */
@Slf4j
public final class UrlRedirects {

    private static final String URL_REDIRECT = "urlRedirect";

    private UrlRedirects() {
    }

    /**
     * Returns the URL to redirect to, or an empty string when no redirect applies.
     *
     * <p>Experiments are taken in order. Those that are not redirect experiments (no
     * {@code urlPatterns}, or no variation with a {@code urlRedirect}) are ignored, as are redirect
     * experiments when {@code currentUrl} or one of their redirect URLs is not an absolute URL. The
     * rest are run with {@code runner} until the user is in one; that experiment decides and no
     * later experiment is run. Its variation's {@code urlRedirect} is used, with the query
     * parameters of {@code currentUrl} merged in when {@code persistQueryString} is set. When that
     * URL is itself targeted by the experiment's {@code urlPatterns}, the user is already there and
     * no redirect applies.
     *
     * @param experiments candidate experiments; null, and null entries, are ignored
     * @param currentUrl  the URL the user is on
     * @param runner      runs one experiment through the caller's entry point, so tracking and
     *                    sticky bucketing behave as for any other experiment
     * @return the absolute redirect URL, or {@code ""}
     */
    public static String findRedirectUrl(@Nullable List<? extends Experiment<?>> experiments,
                                          @Nullable String currentUrl,
                                          Function<Experiment<?>, ExperimentResult<?>> runner) {
        if (experiments == null) {
            return "";
        }
        for (Experiment<?> experiment : experiments) {
            if (experiment == null || !isRedirectExperiment(experiment) || isBlocked(experiment, currentUrl)) {
                continue;
            }
            ExperimentResult<?> result = runner.apply(experiment);
            if (result == null || !Boolean.TRUE.equals(result.getInExperiment())) {
                continue;
            }
            String redirect = urlRedirectOf(result.getValue());
            if (redirect == null || redirect.isEmpty()) {
                return "";
            }
            String url = Boolean.TRUE.equals(experiment.getPersistQueryString())
                    ? mergeQueryStrings(currentUrl, redirect)
                    : redirect;
            if (UrlTargeting.isUrlTargeted(url, experiment.getUrlPatterns())) {
                log.debug("Skipping redirect because the current URL matches the redirect URL: {}", experiment.getKey());
                return "";
            }
            return url;
        }
        return "";
    }

    /**
     * Returns {@code redirectUrl} with the query parameters of {@code currentUrl} added, except
     * those the redirect URL already sets. When either URL is not absolute, returns
     * {@code redirectUrl} unchanged.
     *
     * @param currentUrl  the URL whose query parameters are carried over
     * @param redirectUrl the redirect target
     * @return the merged URL
     */
    public static String mergeQueryStrings(@Nullable String currentUrl, String redirectUrl) {
        WhatwgUrl current = currentUrl == null ? null : WhatwgUrl.parse(currentUrl, null);
        WhatwgUrl redirect = WhatwgUrl.parse(redirectUrl, null);
        if (current == null || redirect == null) {
            return redirectUrl;
        }
        List<String[]> params = redirect.searchParams();
        boolean changed = false;
        for (String[] param : current.searchParams()) {
            if (!containsName(params, param[0])) {
                params.add(param);
                changed = true;
            }
        }
        return changed ? redirect.hrefWithSearchParams(params) : redirect.href();
    }

    private static boolean isRedirectExperiment(Experiment<?> experiment) {
        if (experiment.getUrlPatterns() == null || experiment.getVariations() == null) {
            return false;
        }
        for (Object variation : experiment.getVariations()) {
            JsonObject object = asJsonObject(variation);
            if (object != null && object.has(URL_REDIRECT)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isBlocked(Experiment<?> experiment, @Nullable String currentUrl) {
        if (currentUrl == null || WhatwgUrl.parse(currentUrl, null) == null) {
            return true;
        }
        for (Object variation : experiment.getVariations()) {
            String redirect = urlRedirectOf(variation);
            if (redirect != null && !redirect.isEmpty() && WhatwgUrl.parse(redirect, null) == null) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    private static String urlRedirectOf(@Nullable Object variation) {
        JsonObject object = asJsonObject(variation);
        if (object == null) {
            return null;
        }
        JsonElement redirect = object.get(URL_REDIRECT);
        return redirect != null && redirect.isJsonPrimitive() && redirect.getAsJsonPrimitive().isString()
                ? redirect.getAsString()
                : null;
    }

    @Nullable
    private static JsonObject asJsonObject(@Nullable Object value) {
        if (value == null) {
            return null;
        }
        JsonElement element;
        if (value instanceof JsonElement) {
            element = (JsonElement) value;
        } else {
            try {
                element = GrowthBookJsonUtils.getInstance().gson.toJsonTree(value);
            } catch (RuntimeException e) {
                log.debug("Variation value cannot be read as JSON: {}", value.getClass().getName(), e);
                return null;
            }
        }
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static boolean containsName(List<String[]> params, String name) {
        for (String[] param : params) {
            if (param[0].equals(name)) {
                return true;
            }
        }
        return false;
    }
}
