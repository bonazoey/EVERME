package com.example.everme.common;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * JSON 객체는 Map, 배열은 List, 나머지는 String·Number·Boolean·null로 다룬다.
 *
 * <p>
 * JsonNode의 path(...).asText()처럼 "없거나 형이 다르면 기본값"으로 읽는 동작을 같은 의미로 제공한다. 문자열 변환은
 * 반드시 write(...)를
 * 쓴다. Map.toString()은 JSON이 아니다.
 */
public final class JsonUtils {
    // 객체를 만들지 않고 정적 메소드로만 사용하도록 생성자를 막는다.
    private JsonUtils() {
    }

    // DB의 JSON 문자열을 읽는다. 값이 null이면 그대로 돌려준다.
    public static Object parse(ObjectMapper json, Object value) {
        return value == null ? null : read(json, value.toString());
    }

    // JSON을 읽어 객체로 꺼낸다. 객체가 아니면 새 빈 객체를 돌려준다.
    public static Map<String, Object> parseMap(ObjectMapper json, Object value) {
        return map(parse(json, value));
    }

    // 내용을 추가하고 바꿀 수 있는 빈 객체를 만든다.
    public static Map<String, Object> object() {
        return new LinkedHashMap<String, Object>();
    }

    // 내용을 추가하고 바꿀 수 있는 빈 목록을 만든다.
    public static List<Object> array() {
        return new ArrayList<Object>();
    }

    // 객체이면 같은 객체를 돌려주고, 아니면 새 빈 객체를 만든다.
    @SuppressWarnings("unchecked")
    public static Map<String, Object> map(Object value) {
        return value instanceof Map ? (Map<String, Object>) value : new LinkedHashMap<String, Object>();
    }

    // 목록이면 같은 목록을 돌려주고, 아니면 새 빈 목록을 만든다.
    @SuppressWarnings("unchecked")
    public static List<Object> list(Object value) {
        return value instanceof List ? (List<Object>) value : new ArrayList<Object>();
    }

    // 여러 키를 차례로 따라 값을 찾는다. 중간에 키나 객체가 없으면 null을 돌려준다.
    public static Object path(Object node, String... keys) {
        Object current = node;
        for (String key : keys) {
            if (!(current instanceof Map<?, ?> map)) {
                return null;
            }
            current = map.get(key);
        }
        return current;
    }

    // 부모에서 자식 객체를 꺼낸다. 없거나 객체가 아니면 새 객체로 교체한다.
    public static Map<String, Object> child(Map<String, Object> parent, String key) {
        Object value = parent.get(key);
        if (value instanceof Map) {
            return map(value);
        }
        Map<String, Object> created = object();
        parent.put(key, created);
        return created;
    }

    // 부모에서 자식 목록을 꺼낸다. 없거나 목록이 아니면 새 목록으로 교체한다.
    public static List<Object> childList(Map<String, Object> parent, String key) {
        Object value = parent.get(key);
        if (value instanceof List) {
            return list(value);
        }
        List<Object> created = array();
        parent.put(key, created);
        return created;
    }

    // 값이 객체인지 확인한다.
    public static boolean isMap(Object value) {
        return value instanceof Map;
    }

    // 값이 목록인지 확인한다.
    public static boolean isList(Object value) {
        return value instanceof List;
    }

    // 값이 Java 숫자 타입인지 확인한다.
    public static boolean isNumber(Object value) {
        return value instanceof Number;
    }

    // 값이 문자열인지 확인한다.
    public static boolean isText(Object value) {
        return value instanceof String;
    }

    // 값이 정수용 Java 타입인지 확인한다. 소수 타입의 1.0은 포함하지 않는다.
    public static boolean isIntegral(Object value) {
        return value instanceof Integer
                || value instanceof Long
                || value instanceof Short
                || value instanceof Byte
                || value instanceof BigInteger;
    }

    // 단일 값을 문자열로 읽는다. null·객체·목록이면 빈 문자열을 돌려준다.
    public static String text(Object value) {
        return text(value, "");
    }

    // 단일 값을 문자열로 읽는다. null·객체·목록이면 기본값을 사용한다.
    public static String text(Object value, String fallback) {
        if (value == null || value instanceof Map || value instanceof List) {
            return fallback;
        }
        return value.toString();
    }

    // 값을 int로 바꾼다. 읽지 못하면 0, 범위를 넘으면 오류이며 소수 부분은 버린다.
    public static int integer(Object value) {
        return Math.toIntExact(longValue(value, 0));
    }

    // 값을 long으로 바꾼다. 변환하지 못하면 0이며 소수 부분은 버린다.
    public static long longValue(Object value) {
        return longValue(value, 0);
    }

    // 값을 long으로 바꾼다. 변환하지 못하면 기본값을 사용하며 소수 부분은 버린다.
    public static long longValue(Object value, long fallback) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof Boolean flag) {
            return flag ? 1 : 0;
        }
        if (value instanceof String text) {
            try {
                return Long.parseLong(text.strip());
            } catch (NumberFormatException ignored) {
                try {
                    return (long) Double.parseDouble(text.strip());
                } catch (NumberFormatException alsoIgnored) {
                    return fallback;
                }
            }
        }
        return fallback;
    }

    // 참·거짓을 읽는다. 0이 아닌 숫자와 문자열 true도 참으로 처리한다.
    public static boolean bool(Object value) {
        if (value instanceof Boolean flag) {
            return flag;
        }
        if (value instanceof Number number) {
            return number.doubleValue() != 0;
        }
        return value instanceof String text && "true".equalsIgnoreCase(text.strip());
    }

    // 숫자를 BigDecimal로 바꾼다. 숫자 타입이 아니면 0을 돌려준다.
    public static BigDecimal decimal(Object value) {
        if (value instanceof BigDecimal decimal) {
            return decimal;
        }
        if (value instanceof BigInteger integer) {
            return new BigDecimal(integer);
        }
        if (value instanceof Double || value instanceof Float) {
            return BigDecimal.valueOf(((Number) value).doubleValue());
        }
        if (value instanceof Number number) {
            return BigDecimal.valueOf(number.longValue());
        }
        return BigDecimal.ZERO;
    }

    // 객체와 목록을 재귀적으로 복사한다. 그 밖의 값은 그대로 돌려준다.
    @SuppressWarnings("unchecked")
    public static <T> T copy(T value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = object();
            map.forEach((key, item) -> result.put(String.valueOf(key), copy(item)));
            return (T) result;
        }
        if (value instanceof List<?> items) {
            List<Object> result = array();
            items.forEach(item -> result.add(copy(item)));
            return (T) result;
        }
        return value;
    }

    // Java 값을 JSON 문자열로 바꾸고 실패하면 예외를 알린다.
    public static String write(ObjectMapper json, Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (Exception failure) {
            throw new IllegalStateException("Invalid JSON", failure);
        }
    }

    // JSON 문자열을 객체·목록·문자열·숫자 등으로 읽고 실패하면 예외를 알린다.
    public static Object read(ObjectMapper json, String text) {
        try {
            return json.readValue(text, Object.class);
        } catch (Exception failure) {
            throw new IllegalStateException("Invalid JSON", failure);
        }
    }

    // DTO 같은 Java 값을 JSON에 쓰는 객체·목록 등의 구조로 바꾼다.
    public static Object convert(ObjectMapper json, Object value) {
        return json.convertValue(value, Object.class);
    }
}
