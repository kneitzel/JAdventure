package de.jadventure.world.content.level;

import com.fasterxml.jackson.databind.JsonNode;
import de.jadventure.world.content.WorldProject;
import java.math.BigDecimal;
import java.util.Locale;
import org.jadv.protocol.model.Vocation;
import org.jadv.protocol.terrain.Point;

/** A resolved authored arrival shared by live travel and the editor.
 * @param point exact world position @param facing optional heading in degrees */
public record AuthoredPosition(Point point,Double facing) {
    /** @param value named point metadata @return exact position and optional heading */
    public static AuthoredPosition named(JsonNode value) {
        return new AuthoredPosition(AuthoredArea.coordinate(value),heading(value.get("facing")));
    }

    /**
     * @param points level-local named points
     * @param fragment name or exact coordinate pair
     * @return selected position in metres and any named-point heading
     * @throws IllegalArgumentException if no such named point or coordinate pair can be read
     */
    public static AuthoredPosition position(JsonNode points, String fragment) {
        if (fragment.contains(",")) {
            var axes = fragment.split(",", -1);
            if (axes.length == 2) {
                return new AuthoredPosition(new Point(Double.parseDouble(axes[0]), Double.parseDouble(axes[1])), null);
            }
        } else {
            var value = points.path(fragment);
            if (!value.isMissingNode()) return named(value);
        }
        throw new IllegalArgumentException("Unbekannter Startpunkt " + fragment);
    }

    /**
     * @param value optional exact JSON heading before conversion to runtime double precision
     * @return a representable heading within the authored half-open degree interval
     */
    public static Double heading(JsonNode value) {
        if (value==null) return null;
        if (!value.isNumber() || value.decimalValue().signum()<0
                || value.decimalValue().compareTo(BigDecimal.valueOf(360))>=0) {
            throw new IllegalArgumentException("Ungültige Blickrichtung");
        }
        return Math.min(value.doubleValue(),Math.nextDown(360.0));
    }

    /** @param definition referenced authored class @param values effective fields
     * @return checked permanent class key, with the original filename convention for older definitions */
    public static String vocation(WorldProject.Definition definition,JsonNode values) {
        String path=definition.path();
        String fallback=path.substring("Classes/".length(),path.length()-".json".length()).toLowerCase(Locale.ROOT);
        return Vocation.require(values.path("vocation").asText(fallback)).key();
    }

}
