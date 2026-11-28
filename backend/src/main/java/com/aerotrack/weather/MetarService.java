package com.aerotrack.weather;

import com.aerotrack.config.AeroTrackProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Latest METAR per airport from aviationweather.gov (US government data, public domain), cached per station
 * for the configured time so the service is asked at most once per station per few minutes.
 */
@Service
public class MetarService {

    public static final String SOURCE = "aviationweather.gov (METAR)";
    private static final Logger log = LoggerFactory.getLogger(MetarService.class);
    private static final Pattern WX = Pattern.compile(
            "^(\\+|-|VC)?(MI|BC|PR|DR|BL|SH|TS|FZ)?((?:DZ|RA|SN|SG|IC|PL|GR|GS|UP|BR|FG|FU|VA|DU|SA|HZ|PO|SQ|FC|SS|DS)+)$");
    private static final Pattern VIS_METRES = Pattern.compile("^(\\d{4})(NDV)?$");
    private static final Map<String, String> WX_WORDS = new LinkedHashMap<>();

    static {
        WX_WORDS.put("TS", "thunderstorm");
        WX_WORDS.put("FG", "fog");
        WX_WORDS.put("BR", "mist");
        WX_WORDS.put("HZ", "haze");
        WX_WORDS.put("FU", "smoke");
        WX_WORDS.put("DU", "dust");
        WX_WORDS.put("SA", "sand");
        WX_WORDS.put("RA", "rain");
        WX_WORDS.put("DZ", "drizzle");
        WX_WORDS.put("SH", "showers");
        WX_WORDS.put("SQ", "squalls");
        WX_WORDS.put("GR", "hail");
        WX_WORDS.put("SN", "snow");
        WX_WORDS.put("DS", "duststorm");
        WX_WORDS.put("SS", "sandstorm");
    }

    private record Cached(Instant expires, Optional<Metar> metar) {
    }

    private final AeroTrackProperties.Weather cfg;
    private final JsonMapper json;
    private final Clock clock;
    private final HttpClient http;
    private final ConcurrentHashMap<String, Cached> cache = new ConcurrentHashMap<>();

    public MetarService(AeroTrackProperties props, JsonMapper json, Clock clock) {
        this.cfg = props.weather();
        this.json = json;
        this.clock = clock;
        this.http = HttpClient.newBuilder().connectTimeout(cfg.timeout()).build();
    }

    /** Latest report for an ICAO station, or empty if none, the feature is off, or the service is unreachable. */
    public Optional<Metar> latest(String icao) {
        if (!cfg.enabled() || icao == null || !icao.matches("[A-Z0-9]{4}")) {
            return Optional.empty();
        }
        Cached hit = cache.get(icao);
        if (hit != null && hit.expires().isAfter(clock.instant())) {
            return hit.metar();
        }
        Optional<Metar> metar;
        try {
            metar = fetch(icao);
        } catch (Exception e) {
            log.warn("METAR for {} unavailable: {}", icao, e.toString());
            // Keep a previous report for a little while rather than flapping.
            metar = hit != null ? hit.metar() : Optional.empty();
            cache.put(icao, new Cached(clock.instant().plus(Duration.ofMinutes(1)), metar));
            return metar;
        }
        cache.put(icao, new Cached(clock.instant().plus(cfg.cacheTtl()), metar));
        return metar;
    }

    private Optional<Metar> fetch(String icao) throws Exception {
        String url = cfg.baseUrl() + "/metar?format=json&ids=" + URLEncoder.encode(icao, StandardCharsets.UTF_8);
        HttpResponse<String> res = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(cfg.timeout())
                .header("User-Agent", "aerotrack-prototype").GET().build(), HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() == 204 || res.body().isBlank()) {
            return Optional.empty();
        }
        if (res.statusCode() != 200) {
            throw new IllegalStateException("HTTP " + res.statusCode());
        }
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> list = json.readValue(res.body(), List.class);
        return list.isEmpty() ? Optional.empty() : Optional.of(decode(list.getFirst()));
    }

    /** Decodes one aviationweather.gov JSON record. Package-private for tests. */
    static Metar decode(Map<String, Object> m) {
        String raw = str(m.get("rawOb"));
        String station = str(m.get("icaoId"));
        Instant observed = m.get("obsTime") instanceof Number n ? Instant.ofEpochSecond(n.longValue()) : null;

        Object wdir = m.get("wdir");
        boolean variable = "VRB".equals(wdir);
        Integer windDir = wdir instanceof Number n ? n.intValue() : null;
        Integer wind = intOf(m.get("wspd"));
        Integer gust = intOf(m.get("wgst"));

        List<String> tokens = raw == null ? List.of() : List.of(raw.trim().split("\\s+"));
        Integer visibility = null;
        List<String> codes = new ArrayList<>();
        for (String t : tokens) {
            if (t.equals("CAVOK")) {
                visibility = 10_000;
            }
            Matcher v = VIS_METRES.matcher(t);
            if (visibility == null && v.matches() && !t.equals(station)) {
                int metres = Integer.parseInt(v.group(1));
                visibility = metres >= 9999 ? 10_000 : metres;
            }
            if (t.equals("NOSIG") || t.equals("RMK") || t.startsWith("TEMPO") || t.startsWith("BECMG")) {
                break; // stop before the trend and remarks
            }
            Matcher w = WX.matcher(t);
            if (w.matches()) {
                codes.add(t);
            }
        }
        if (visibility == null) {
            visibility = visibilityFromMiles(m.get("visib"));
        }

        Integer ceiling = null;
        if (m.get("clouds") instanceof List<?> clouds) {
            for (Object o : clouds) {
                if (o instanceof Map<?, ?> c) {
                    String cover = str(c.get("cover"));
                    Integer base = intOf(c.get("base"));
                    if (base != null && ("BKN".equals(cover) || "OVC".equals(cover) || "VV".equals(cover)
                            || "OVX".equals(cover)) && (ceiling == null || base < ceiling)) {
                        ceiling = base;
                    }
                }
            }
        }

        List<String> weather = words(codes);
        boolean low = (visibility != null && visibility < 1_500) || (ceiling != null && ceiling < 500);
        Double temp = doubleOf(m.get("temp"));
        Double dew = doubleOf(m.get("dewp"));
        Integer qnh = intOf(m.get("altim"));
        String category = str(m.get("fltCat"));
        return new Metar(station, observed, raw, windDir, variable, wind, gust, visibility, ceiling, category,
                weather, temp, dew, qnh, low, summary(windDir, variable, wind, gust, visibility, ceiling, weather, temp));
    }

    private static List<String> words(List<String> codes) {
        List<String> out = new ArrayList<>();
        for (String code : codes) {
            String intensity = code.startsWith("+") ? "heavy " : code.startsWith("-") ? "light " : "";
            String body = code.replaceFirst("^(\\+|-|VC)", "");
            List<String> parts = new ArrayList<>();
            for (Map.Entry<String, String> e : WX_WORDS.entrySet()) {
                if (body.contains(e.getKey())) {
                    parts.add(e.getValue());
                }
            }
            if (!parts.isEmpty()) {
                out.add((intensity + String.join(" with ", parts)).trim());
            }
        }
        return out;
    }

    private static String summary(Integer dir, boolean variable, Integer wind, Integer gust, Integer vis,
                                  Integer ceiling, List<String> weather, Double temp) {
        List<String> parts = new ArrayList<>();
        if (wind != null) {
            if (wind == 0) {
                parts.add("Calm");
            } else {
                parts.add("Wind " + (variable ? "variable" : dir == null ? "?" : String.format("%03d°", dir)) + " "
                        + wind + " kt" + (gust != null ? " gusting " + gust : ""));
            }
        }
        if (vis != null) {
            parts.add("Visibility " + (vis >= 10_000 ? "10 km+" : String.format(Locale.ROOT, "%,d m", vis))
                    + (weather.isEmpty() ? "" : " (" + String.join(", ", weather) + ")"));
        } else if (!weather.isEmpty()) {
            parts.add(String.join(", ", weather));
        }
        parts.add(ceiling == null ? "No low cloud ceiling" : String.format(Locale.ROOT, "Cloud ceiling %,d ft", ceiling));
        if (temp != null) {
            parts.add(String.format(Locale.ROOT, "%.0f °C", temp));
        }
        return String.join(" · ", parts);
    }

    private static Integer visibilityFromMiles(Object v) {
        if (v instanceof Number n) {
            double metres = n.doubleValue() * 1609.34;
            return metres >= 9_999 ? 10_000 : (int) Math.round(metres / 100.0) * 100;
        }
        if (v instanceof String s && s.endsWith("+")) {
            return 10_000;
        }
        return null;
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    private static Integer intOf(Object o) {
        return o instanceof Number n ? (int) Math.round(n.doubleValue()) : null;
    }

    private static Double doubleOf(Object o) {
        return o instanceof Number n ? n.doubleValue() : null;
    }
}
