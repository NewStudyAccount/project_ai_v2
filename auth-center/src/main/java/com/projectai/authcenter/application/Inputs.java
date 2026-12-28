package com.projectai.authcenter.application;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import static com.projectai.authcenter.config.Problem.require;

record Inputs(JsonNode body) {
    static Inputs only(JsonNode body, String... names) {
        require(body != null && body.isObject());
        var fields = Set.of(names);
        body.fieldNames().forEachRemaining(k -> require(fields.contains(k)));
        return new Inputs(body);
    }
    static String recordId(String value) {
        require(value != null && value.matches("[1-9][0-9]{17}"));
        return value;
    }

    String systemRole() {
        require(body.has("role"));
        return body.get("role").isNull()?null:com.projectai.authcenter.modules.access.Access.role(text("role"));
    }

    Map<String,String> initialGrants() {
        if (!body.has("initialGrants")) return Map.of();
        var entries=body.get("initialGrants");
        require(entries.isArray() && entries.size()<=100);
        var grants=new TreeMap<String,String>();
        for (var node:entries) {
            var input=only(node,"systemKey","role");
            var role=input.systemRole();
            require(role!=null && grants.put(input.text("systemKey"),role)==null);
        }
        return grants;
    }

    String text(String key) {
        var value = body.path(key);
        require(value.isTextual() && !value.asText().isBlank());
        return value.asText();
    }
    String rawText(String key) {
        var value = body.path(key);
        require(value.isTextual());
        return value.asText();
    }
    String optionalRaw(String key) { return body.has(key) ? rawText(key) : null; }
    String optional(String key) { return body.has(key) ? text(key) : null; }
    Boolean flag(String key) {
        if (!body.has(key)) return null;
        require(body.get(key).isBoolean());
        return body.get(key).booleanValue();
    }
    long version() {
        var value = body.path("version");
        require(value.isIntegralNumber() && value.canConvertToLong() && value.asLong() >= 0 && value.asLong() <= 4294967295L);
        return value.asLong();
    }
    List<String> list(String key) {
        if (!body.has(key)) return null;
        var array = body.get(key);
        require(array.isArray() && !array.isEmpty() && array.size() <= 100);
        var result = new LinkedHashSet<String>();
        for (var v : array) require(v.isTextual() && !v.asText().isBlank() && result.add(v.asText()));
        return List.copyOf(result);
    }
    List<String> optionalList(String key) {
        if (!body.has(key)) return List.of();
        var array = body.get(key);
        require(array.isArray() && array.size() <= 100);
        var result = new LinkedHashSet<String>();
        for (var v : array) require(v.isTextual() && !v.asText().isBlank() && result.add(v.asText()));
        return List.copyOf(result);
    }
}
