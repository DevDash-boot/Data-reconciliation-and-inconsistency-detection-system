package com.example.recon.ai;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 응답 record 에서 JSON 스키마를 만든다. Ollama 의 format 에 넘긴다.
 * (Claude 는 SDK 가 같은 일을 해 준다)
 * 지원 타입: String, enum, int/long/double/boolean(래퍼 포함), List, 중첩 record.
 * 모든 필드는 required, 정의하지 않은 필드는 허용하지 않는다.
 */
public final class JsonSchemas {

    private JsonSchemas() {
    }

    public static Map<String, Object> of(Class<?> type) {
        if (!type.isRecord()) {
            throw new IllegalArgumentException("응답 타입은 record 여야 합니다: " + type.getName());
        }
        return schema(type);
    }

    private static Map<String, Object> schema(Type type) {
        Map<String, Object> s = new LinkedHashMap<>();
        if (type instanceof ParameterizedType p && p.getRawType() == List.class) {
            s.put("type", "array");
            s.put("items", schema(p.getActualTypeArguments()[0]));
            return s;
        }
        if (!(type instanceof Class<?> c)) {
            throw new IllegalArgumentException("지원하지 않는 타입입니다: " + type);
        }
        if (c == String.class) {
            s.put("type", "string");
        } else if (c.isEnum()) {
            s.put("type", "string");
            s.put("enum", Arrays.stream(c.getEnumConstants()).map(e -> ((Enum<?>) e).name()).toList());
        } else if (c == int.class || c == Integer.class || c == long.class || c == Long.class) {
            s.put("type", "integer");
        } else if (c == double.class || c == Double.class) {
            s.put("type", "number");
        } else if (c == boolean.class || c == Boolean.class) {
            s.put("type", "boolean");
        } else if (c.isRecord()) {
            Map<String, Object> props = new LinkedHashMap<>();
            List<String> required = new ArrayList<>();
            for (RecordComponent rc : c.getRecordComponents()) {
                Map<String, Object> prop = schema(rc.getGenericType());
                String description = description(rc);
                if (description != null) {
                    prop.put("description", description);
                }
                props.put(rc.getName(), prop);
                required.add(rc.getName());
            }
            s.put("type", "object");
            s.put("properties", props);
            s.put("required", required);
            s.put("additionalProperties", false);
        } else {
            throw new IllegalArgumentException("지원하지 않는 타입입니다: " + c.getName());
        }
        return s;
    }

    /** 이 어노테이션은 record component 대상이 아니라서 접근자 메서드로 전파된다 */
    private static String description(RecordComponent rc) {
        JsonPropertyDescription d = rc.getAccessor().getAnnotation(JsonPropertyDescription.class);
        return d == null ? null : d.value();
    }
}
