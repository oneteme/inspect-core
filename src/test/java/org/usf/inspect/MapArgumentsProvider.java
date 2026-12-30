package org.usf.inspect;

import static java.util.Collections.emptyMap;
import static java.util.Objects.isNull;
import static java.util.Objects.nonNull;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.MonthDay;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.ArgumentsProvider;
import org.junit.jupiter.params.support.AnnotationConsumer;

import lombok.extern.slf4j.Slf4j;

/**
 * 
 * @author u$f
 *
 */
@Slf4j
public class MapArgumentsProvider implements ArgumentsProvider, AnnotationConsumer<EntrySource> {
	
	private static String MAP_KEY = "$map";
	
	private EntrySource source;
	
	@Override
	public void accept(EntrySource source) {
		this.source = source;
	}

	@Override
	public Stream<Arguments> provideArguments(ExtensionContext context) throws Exception {
		var params = argumentKeys(context);
		var stream = Stream.<Arguments>builder();
		if(nonNull(source)) {
			for(var row : source.value()) {
				if(row.isBlank()) {
					stream.add(Arguments.of(emptyMap()));
				}
				else {
					var arr = row.split(",");
					var map = new LinkedHashMap<>();
					for(var str : arr) {
						String key = str;
						String type = null;
						String value = null;
						var idx = str.indexOf('=');
						if(idx > 0 ) {
							var idx2 = str.indexOf(':');
							key = str.substring(0, idx).trim();
							if(idx2 > 0 && idx2 > idx && idx2 <str.length()) {
								value = str.substring(idx+1, idx2).trim();
								type = str.substring(idx2+1).trim();
							}
							else {
								value = str.substring(idx+1).trim();
							}
						}
						var parser = params.get(key);
						if(nonNull(parser)) {
							if(nonNull(type) && !type.isBlank()) { //convert file,call,..
								log.warn("parameter '{}' has a type '{}' but will be ignored because the parameter type is already known", key, type);
							}
							map.put(key, parser.parse(value));
						}
						else {
							map.put(key, eval(value, type));
						}
					}
					var args = new ArrayList<>();
					for(var e : params.entrySet()) {
						args.add(e.getKey() == MAP_KEY ? map : map.remove(e.getKey()));
					}
					stream.add(Arguments.of(args.toArray()));
				}
			}
		}
		return stream.build();
	}
	
	static Map<String, Parser<?>> argumentKeys(ExtensionContext context) {
		var map = new LinkedHashMap<String, Parser<?>>();
		var arr = context.getRequiredTestMethod().getParameters();
		for(int i=0; i<arr.length; i++) {
			var key = arr[i].getType().isAssignableFrom(Map.class) 
					? MAP_KEY
					: arr[i].getName();
			map.put(key, parserFor(arr[i].getType()));
		}
		return map;
	}

	
	static Object eval(String value, String type) throws Exception {
		if(nonNull(type) && !type.isBlank()) {
			Parser<?> fn = switch(type) {
				case "char", "Char" -> parserFor(Character.class);
				case "byte", "Byte" -> parserFor(Byte.class);
				case "short", "Short" -> parserFor(Short.class);
				case "int", "Integer" -> parserFor(Integer.class);
				case "long", "Long" -> parserFor(Long.class);
				case "float", "Float" -> parserFor(Float.class);
				case "double", "Double" -> parserFor(Double.class);
				case "boolean", "Boolean" -> parserFor(Boolean.class);
				case "BigInteger"-> parserFor(BigInteger.class);
				case "BigDecimal"-> parserFor(BigDecimal.class);
				case "Instant" -> parserFor(Instant.class);
				case "Date" -> parserFor(LocalDate.class);
				case "Time" -> parserFor(LocalTime.class);
				case "Datetime" -> parserFor(LocalDateTime.class);
				case "OffsetDatetime" -> parserFor(OffsetDateTime.class);
				case "ZonedDatetime" -> parserFor(ZonedDateTime.class);
				case "YearMonth" -> parserFor(YearMonth.class);
				case "MonthDay" -> parserFor(MonthDay.class);
				case "Duration" -> parserFor(Duration.class);
				case "UUID" -> parserFor(UUID.class);
				case "class", "Class" -> parserFor(Class.class);
				case "new" -> v-> Class.forName(v).getDeclaredConstructor().newInstance(); 
				//file, enum, call !?
				default -> Parser.NO_PARSER;
			};
			try {
				return fn.parse(value);
			}
			catch (Exception e) {
				throw new IllegalArgumentException("failed to parse value '" + value + "' as " + type, e);
			}
		}
		return value;
	}
	
	
	@SuppressWarnings("unchecked")
	static <T> Parser<T> parserFor(Class<T> type){
		var fn = (Parser<T>) lookupParser(type);
		return v-> isNull(v) ? null : fn.parse(v);
	}
	
	@SuppressWarnings({ "unchecked", "rawtypes" })
	private static Parser<?> lookupParser(Class<?> type) {
		if(type == String.class || type == CharSequence.class || type == Object.class) return Parser.NO_PARSER;
		if(type == char.class || type == Character.class) return MapArgumentsProvider::parseChar;
		if(type == boolean.class || type == Boolean.class) return MapArgumentsProvider::parseBoolean;
		if(type == byte.class || type == Byte.class) return Byte::valueOf;
		if(type == short.class || type == Short.class) return Short::valueOf;
		if(type == int.class || type == Integer.class) return Integer::valueOf;
		if(type == long.class || type == Long.class) return Long::valueOf;
		if(type == float.class || type == Float.class) return Float::valueOf;
		if(type == double.class || type == Double.class) return Double::valueOf;
		if(type == BigInteger.class) return BigInteger::new;
		if(type == BigDecimal.class) return BigDecimal::new;
		if(type == Instant.class) return Instant::parse;
		if(type == LocalDate.class) return LocalDate::parse;
		if(type == LocalTime.class) return LocalTime::parse;
		if(type == LocalDateTime.class) return LocalDateTime::parse;
		if(type == OffsetDateTime.class) return OffsetDateTime::parse;
		if(type == ZonedDateTime.class) return ZonedDateTime::parse;
		if(type == YearMonth.class) return YearMonth::parse;
		if(type == MonthDay.class) return MonthDay::parse;
		if(type == Duration.class) return Duration::parse;
		if(type == UUID.class) return UUID::fromString;
		if(type == Class.class) return Class::forName;
		if(type.isEnum()) return v-> Enum.valueOf((Class<? extends Enum>) type, v);
		return v-> { //fails only if a value is actually parsed (e.g. Map parameter is never parsed)
			throw new IllegalArgumentException("unsupported type " + type.getName() + " for value '" + v + "'");
		};
	}
	
	private static Character parseChar(String v) {
		if(v.length() == 1) {
			return v.charAt(0);
		}
		throw new IllegalArgumentException("expected a single character but was '" + v + "'");
	}
	
	private static Boolean parseBoolean(String v) {
		if("true".equalsIgnoreCase(v)) {
			return true;
		}
		if("false".equalsIgnoreCase(v)) {
			return false;
		}
		throw new IllegalArgumentException("expected true or false but was '" + v + "'");
	}
	
	@FunctionalInterface
	interface Parser<T> {
		
		T parse(String v) throws Exception;
		
		static Parser<String> NO_PARSER = v-> v;
	}	
}
