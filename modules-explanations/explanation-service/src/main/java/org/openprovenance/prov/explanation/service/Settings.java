package org.openprovenance.prov.explanation.service;

import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** The service's settings, from the environment. There is no address of the store: the service calls nobody. */
public record Settings(InetSocketAddress listen, String catalogue, Path descriptor, List<String> libraries, List<String> plans, Path known, Path lexicon,
                       String provHost, String provApi, int calls, int maxBody, String commit) {
    public static Settings of(Map<String, String> env) {
        String listen = env.getOrDefault("EXPLAINER_LISTEN", "127.0.0.1:7094");
        int colon = listen.lastIndexOf(':');
        if (colon < 1) throw new IllegalArgumentException("EXPLAINER_LISTEN is host:port, not " + listen);
        return new Settings(new InetSocketAddress(listen.substring(0, colon), number("EXPLAINER_LISTEN's port", listen.substring(colon + 1), 0, 65535)),
                needed(env, "EXPLAINER_CATALOGUE", "the package of the catalogue's CatalogueDispatcher"),
                Path.of(needed(env, "EXPLAINER_DESCRIPTOR", "the catalogue's descriptor, the very file that the store is given")),
                names(needed(env, "EXPLAINER_LIBRARIES", "the libraries of plans, files of the class path, separated by ','")),
                names(env.getOrDefault("EXPLAINER_PLANS", "")),
                env.getOrDefault("EXPLAINER_KNOWN", "").isBlank() ? null : Path.of(env.get("EXPLAINER_KNOWN")),
                Path.of(needed(env, "EXPLAINER_LEXICON", "the folder of the lexicon, a copy of this service's own (ownCopy.sh)")),
                needed(env, "PROV_HOST", "as the store's"), needed(env, "PROV_API", "as the store's"),
                number("EXPLAINER_CALLS", env.getOrDefault("EXPLAINER_CALLS", "8"), 1, 256),
                number("EXPLAINER_MAX_BODY", env.getOrDefault("EXPLAINER_MAX_BODY", "16777216"), 1, Integer.MAX_VALUE - 16),
                env.getOrDefault("EXPLAINER_COMMIT", "unknown"));
    }

    private static List<String> names(String list) {
        // (the Java service's settings name a library with a "/" first: the same value serves here)
        return Arrays.stream(list.split(",")).map(String::strip).map(n -> n.startsWith("/") ? n.substring(1) : n).filter(n -> !n.isEmpty()).toList();
    }

    private static String needed(Map<String, String> env, String name, String what) {
        String value = env.get(name);
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is not set: " + what);
        return value;
    }

    private static int number(String name, String value, int least, int most) {
        try {
            int number = Integer.parseInt(value);
            if (number >= least && number <= most) return number;
        } catch (NumberFormatException e) {
            // said below
        }
        throw new IllegalArgumentException(name + " is a number from " + least + " to " + most + ", not " + value);
    }
}
