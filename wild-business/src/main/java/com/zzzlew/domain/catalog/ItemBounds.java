package com.zzzlew.domain.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zzzlew.exception.BusinessException;

import java.util.HashMap;
import java.util.Map;

public final class ItemBounds {
    private static final double[] ORIGIN = {0, 0, 0};
    private static final double[] UNIT = {1, 1, 1};

    private static final class Bounds {
        private final double[] low = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
        private final double[] high = {Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};

        void include(double x, double y, double z) {
            double[] point = {x, y, z};
            for (int i = 0; i < 3; i++) {
                low[i] = Math.min(low[i], point[i]);
                high[i] = Math.max(high[i], point[i]);
            }
        }

        double[] size() {
            double[] result = new double[3];
            for (int i = 0; i < 3; i++) {
                double extent = high[i] - low[i];
                if (!Double.isFinite(extent)) {
                    throw new BusinessException(422, "物品尺寸超出可测量范围");
                }
                result[i] = Math.rint(extent * 1000) / 1000;
            }
            return result;
        }
    }

    private ItemBounds() {
    }

    public static double[] measure(ObjectNode blueprint) {
        JsonNode geometry = blueprint.path("geometry");
        Bounds total = new Bounds();
        Map<String, Bounds> templates = new HashMap<>();
        geometry.path("templates").fields().forEachRemaining(template -> templates.put(template.getKey(), local(template.getValue())));
        for (JsonNode part : geometry.path("elements")) {
            if (!"boolean".equals(part.path("kind").asText())) {
                place(total, local(part), part);
            }
        }
        for (JsonNode instance : geometry.path("instances")) {
            place(total, templates.get(instance.path("ref").asText()), instance);
        }
        return total.size();
    }

    private static Bounds local(JsonNode node) {
        String shape = "primitive".equals(node.path("type").asText()) ? node.path("shape").asText()
                : node.path("kind").asText();
        double radius = num(node, "radius");
        double height = num(node, "height");
        Bounds result = new Bounds();
        switch (shape) {
            case "box" -> {
                double[] size = vector(node.path("dimensions"), ORIGIN);
                result.include(-size[0] / 2, -size[1] / 2, -size[2] / 2);
                result.include(size[0] / 2, size[1] / 2, size[2] / 2);
            }
            case "sphere" -> {
                result.include(-radius, -radius, -radius);
                result.include(radius, radius, radius);
            }
            case "cylinder" -> {
                radius = Math.max(radius, Math.max(num(node, "radiusTop"), num(node, "radiusBottom")));
                result.include(-radius, -height / 2, -radius);
                result.include(radius, height / 2, radius);
            }
            case "cone" -> {
                result.include(-radius, 0, -radius);
                result.include(radius, 0, radius);
                result.include(node.path("apexOffset").path(0).asDouble(), height, node.path("apexOffset").path(1).asDouble());
            }
            case "wedge" -> {
                double x = num(node, "width") / 2;
                double z = num(node, "depth") / 2;
                height = Math.max(node.path("endHeights").path(0).asDouble(), node.path("endHeights").path(1).asDouble());
                result.include(-x, 0, -z);
                result.include(x, height, z);
            }
            case "revolve" -> {
                for (JsonNode point : node.path("section").path("outer")) {
                    radius = Math.abs(point.path(0).asDouble());
                    double y = point.path(1).asDouble();
                    result.include(-radius, y, -radius);
                    result.include(radius, y, radius);
                }
            }
            case "profile_sweep", "sweep" -> sweep(node, shape, result);
            case "surface" -> {
                for (JsonNode row : node.path("controlGrid")) {
                    for (JsonNode point : row) {
                        double[] xyz = vector(point, ORIGIN);
                        result.include(xyz[0], xyz[1], xyz[2]);
                    }
                }
            }
            case "extrude" -> {
                double[] direction = vector(node.path("vector"), ORIGIN);
                includeProfile(result, node.path("profile").path("outer"), 0, 0, 0, 0);
                includeProfile(result, node.path("profile").path("outer"), direction[0], direction[1], direction[2], 0);
            }
            case "pyramid" -> {
                includeProfile(result, node.path("base"), 0, 0, 0, 0);
                result.include(node.path("apexOffset").path(0).asDouble(), height, node.path("apexOffset").path(1).asDouble());
            }
            case "frustum" -> {
                includeProfile(result, node.path("bottom").path("outer"), 0, 0, 0, 0);
                includeProfile(result, node.path("top").path("outer"), node.path("topOffset").path(0).asDouble(),
                        height, node.path("topOffset").path(1).asDouble(), 0);
            }
            case "loft" -> {
                for (JsonNode section : node.path("sections")) {
                    includeProfile(result, section.path("profile").path("outer"), section.path("offset").path(0).asDouble(),
                            num(section, "height"), section.path("offset").path(1).asDouble(), num(section, "twist"));
                }
            }
            default -> throw new BusinessException(422, "无法获取 " + shape + " 的局部范围");
        }
        return result;
    }

    private static void sweep(JsonNode node, String shape, Bounds bounds) {
        double radius = 0;
        if ("profile_sweep".equals(shape)) {
            radius = node.has("profile") ? profileRadius(node.path("profile")) : node.path("radius").asDouble(0.05);
        } else if (node.has("profile")) {
            radius = profileRadius(node.path("profile").path("outer"));
        } else {
            for (JsonNode section : node.path("sections")) {
                radius = Math.max(radius, profileRadius(section.path("profile").path("outer")));
            }
        }
        for (JsonNode point : node.path("path")) {
            double[] xyz = vector(point, ORIGIN);
            bounds.include(xyz[0] - radius, xyz[1] - radius, xyz[2] - radius);
            bounds.include(xyz[0] + radius, xyz[1] + radius, xyz[2] + radius);
        }
    }

    private static double profileRadius(JsonNode profile) {
        double radius = 0;
        for (JsonNode point : profile) {
            radius = Math.max(radius, Math.hypot(point.path(0).asDouble(), point.path(1).asDouble()));
        }
        return radius;
    }

    private static void includeProfile(Bounds bounds, JsonNode profile, double dx, double height, double dz, double twist) {
        double cosine = Math.cos(twist);
        double sine = Math.sin(twist);
        for (JsonNode point : profile) {
            double x = point.path(0).asDouble();
            double z = point.path(1).asDouble();
            bounds.include(x * cosine + z * sine + dx, height, -x * sine + z * cosine + dz);
        }
    }

    private static void place(Bounds total, Bounds local, JsonNode node) {
        double[] center = vector(node.path("position"), ORIGIN);
        double[] rotation = vector(node.path("rotation"), ORIGIN);
        double[] scale = vector(node.path("scale"), UNIT);
        double cx = Math.cos(rotation[0]), cy = Math.cos(rotation[1]), cz = Math.cos(rotation[2]);
        double sx = Math.sin(rotation[0]), sy = Math.sin(rotation[1]), sz = Math.sin(rotation[2]);
        for (int corner = 0; corner < 8; corner++) {
            double x = axis(local, 0, corner) * scale[0];
            double y = axis(local, 1, corner) * scale[1];
            double z = axis(local, 2, corner) * scale[2];
            double rzX = cz * x - sz * y;
            double rzY = sz * x + cz * y;
            double ryX = cy * rzX + sy * z;
            double ryZ = -sy * rzX + cy * z;
            total.include(ryX + center[0], cx * rzY - sx * ryZ + center[1], sx * rzY + cx * ryZ + center[2]);
        }
    }

    private static double axis(Bounds bounds, int axis, int corner) {
        return (corner & (1 << axis)) == 0 ? bounds.low[axis] : bounds.high[axis];
    }

    private static double num(JsonNode node, String field) {
        return node.path(field).asDouble();
    }

    private static double[] vector(JsonNode node, double[] defaults) {
        return node.isArray() ? new double[]{node.path(0).asDouble(), node.path(1).asDouble(), node.path(2).asDouble()} : defaults;
    }
}
