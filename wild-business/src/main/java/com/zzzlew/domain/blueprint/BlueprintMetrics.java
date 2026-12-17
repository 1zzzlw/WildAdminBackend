package com.zzzlew.domain.blueprint;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class BlueprintMetrics {
    private record Floor(double y, double left, double right, double bottom, double top) {
    }

    private BlueprintMetrics() {
    }

    public static Map<String, Object> calculate(JsonNode blueprint) {
        List<Floor> floors = new ArrayList<>();
        double minX = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        for (JsonNode element : blueprint.path("geometry").path("elements")) {
            JsonNode from = element.path("from");
            JsonNode to = element.path("to");
            if (!point(from) || !point(to)) {
                continue;
            }
            double left = Math.min(from.get(0).doubleValue(), to.get(0).doubleValue());
            double right = Math.max(from.get(0).doubleValue(), to.get(0).doubleValue());
            double bottom = Math.min(from.get(2).doubleValue(), to.get(2).doubleValue());
            double top = Math.max(from.get(2).doubleValue(), to.get(2).doubleValue());
            minX = Math.min(minX, left);
            maxX = Math.max(maxX, right);
            minZ = Math.min(minZ, bottom);
            maxZ = Math.max(maxZ, top);
            if ("floor".equals(element.path("type").asText())) {
                floors.add(new Floor(Math.min(from.get(1).doubleValue(), to.get(1).doubleValue()),
                        left, right, bottom, top));
            }
        }
        Double area = null;
        Double width = null;
        Double depth = null;
        String kind = "unavailable";
        if (!floors.isEmpty()) {
            double ground = floors.stream().mapToDouble(Floor::y).min().orElseThrow();
            List<Floor> footprint = floors.stream().filter(floor -> Math.abs(floor.y() - ground) < 0.01).toList();
            width = footprint.stream().mapToDouble(Floor::right).max().orElseThrow()
                    - footprint.stream().mapToDouble(Floor::left).min().orElseThrow();
            depth = footprint.stream().mapToDouble(Floor::top).max().orElseThrow()
                    - footprint.stream().mapToDouble(Floor::bottom).min().orElseThrow();
            area = unionArea(footprint);
            kind = "floor_union";
        } else if (Double.isFinite(minX)) {
            width = maxX - minX;
            depth = maxZ - minZ;
            area = width * depth;
            kind = "bounds";
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("footprint_area", area);
        result.put("footprint_width", width);
        result.put("footprint_depth", depth);
        result.put("footprint_kind", kind);
        return result;
    }

    private static boolean point(JsonNode value) {
        if (!value.isArray() || value.size() != 3) {
            return false;
        }
        for (JsonNode coordinate : value) {
            if (!coordinate.isNumber() || !Double.isFinite(coordinate.doubleValue())) {
                return false;
            }
        }
        return true;
    }

    private static double unionArea(List<Floor> floors) {
        double[] x = floors.stream().flatMapToDouble(floor -> java.util.stream.DoubleStream.of(floor.left(), floor.right()))
                .distinct().sorted().toArray();
        double area = 0;
        for (int i = 1; i < x.length; i++) {
            double left = x[i - 1];
            double right = x[i];
            List<Floor> overlapping = floors.stream().filter(floor -> floor.left() < right && floor.right() > left)
                    .sorted(Comparator.comparingDouble(Floor::bottom)).toList();
            double end = Double.NEGATIVE_INFINITY;
            for (Floor floor : overlapping) {
                area += (right - left) * Math.max(0, floor.top() - Math.max(floor.bottom(), end));
                end = Math.max(end, floor.top());
            }
        }
        return area;
    }
}
