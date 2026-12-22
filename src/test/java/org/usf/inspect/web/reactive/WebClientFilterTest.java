package org.usf.inspect.web.reactive;

import static java.time.Duration.ofMillis;
import static java.time.Instant.now;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.web.reactive.function.client.ExchangeFilterFunctions.statusError;
import static org.usf.inspect.HttpAction.EXECUTION;
import static org.usf.inspect.HttpAction.INITIALIZATION;
import static org.usf.inspect.HttpAction.TRANSMISSION;
import static org.usf.inspect.core.DualEventTracer.CNX_ABORTED;
import static org.usf.inspect.core.TestTraceHub.getTraces;
import static org.usf.inspect.core.TraceAssertions.assertExceptionTrace;
import static org.usf.inspect.core.TraceAssertions.assertRequestSignal;
import static org.usf.inspect.core.TraceAssertions.assertRequestStage;
import static org.usf.inspect.core.TraceAssertions.assertRequestUpdate;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.usf.inspect.EventTrace;
import org.usf.inspect.HttpRequestSignal;
import org.usf.inspect.HttpRequestStage;
import org.usf.inspect.HttpRequestUpdate;
import org.usf.inspect.core.TestTraceHub;
import org.usf.inspect.web.WebUtils;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;

/**
 * Test / debug du {@link WebClientFilter} sur les réponses en erreur (5xx) et les annulations.
 * 
 * @author u$f
 */
@ExtendWith(TestTraceHub.class)
class WebClientFilterTest {

	private final MockWebServer server = new MockWebServer();

	/** chaîne standard : WebClientFilter voit la réponse brute (500 => doOnNext) */
	private final WebClient client = WebClient.builder()
			.filter(new WebClientFilter())
			.build();

	/** statusError est enregistré APRÈS => plus proche du socket => 500 remonte en doOnError dans WebClientFilter */
	private final WebClient errorClient = WebClient.builder()
			.filter(new WebClientFilter())
			.filter(statusError(HttpStatusCode::isError, r-> new IllegalStateException("status=" + r.statusCode().value())))
			.build();

	@BeforeEach
	void setUp() throws IOException {
		server.start();
	}

	@AfterEach
	void tearDown() throws IOException {
		dump(getTraces());
		server.close();
	}

	@ParameterizedTest
	@ValueSource(ints = {200, 201, 202})
	void test_http_call_success(int status) {
		server.enqueue(new MockResponse().setResponseCode(status).setBody("OK"));
		var url = server.url("/api").toString();

		var start = now();
		assertDoesNotThrow(()-> client.get().uri(url).retrieve().toEntity(String.class).block());
		var end = now();

		assertRequestTraces(status, start, end, "OK", getTraces());
	}

	@ParameterizedTest
	@ValueSource(ints = {400, 404, 500, 502, 503})
	void test_http_call_error(int status) {
		server.enqueue(new MockResponse().setResponseCode(status)
				.setHeader("Content-Type", "text/plain")
				.setBody("not OK"));
		var url = server.url("/api").toString();

		var start = now();
		assertThrows(WebClientResponseException.class, ()-> client.get().uri(url).retrieve().toEntity(String.class).block());
		var end = now();

		var upd = assertRequestTraces(status, start, end, "not OK", getTraces());
		assertEquals("text/plain", upd.getContentType());
	}

	@Test
	void test_http_call_500_exchange_to_mono() {
		server.enqueue(new MockResponse().setResponseCode(500).setBody("not OK"));
		var url = server.url("/api").toString();

		var start = now();
		var body = client.get().uri(url)
				.exchangeToMono(r-> r.bodyToMono(String.class)) //pas d'exception, lecture du body
				.block();
		var end = now();

		assertEquals("not OK", body);
		assertRequestTraces(500, start, end, "not OK", getTraces());
	}

	/**
	 * Reproduit le cas où la 500 arrive dans doOnError (filtre de conversion placé après WebClientFilter).
	 * => res == null dans exchangeStage, seul resolveStatus est appliqué.
	 */
	@Test
	void test_http_call_500_through_on_error() {
		server.enqueue(new MockResponse().setResponseCode(500)
				.setHeader("Content-Type", "text/plain")
				.setBody("not OK"));
		var url = server.url("/api").toString();

		var start = now();
		assertThrows(IllegalStateException.class, ()-> errorClient.get().uri(url).retrieve().toEntity(String.class).block());
		var end = now();

		var traces = getTraces();
		assertEquals(5, traces.size()); //signal, INITIALIZATION, EXECUTION, exception, update
		var idx = 0;
		var sgn = assertRequestSignal("http", server.getHostName(), server.getPort(), null, start, HttpRequestSignal.class, traces.get(idx++));
		var ini = assertRequestStage(INITIALIZATION.name(), null, sgn.getId(), idx, null, sgn.getStart(), HttpRequestStage.class, traces.get(idx++));
		var exe = assertRequestStage(EXECUTION.name(), null, sgn.getId(), idx, null, ini.getEnd(), HttpRequestStage.class, traces.get(idx++));
		assertExceptionTrace(exe.getOrder(), sgn.getId(), traces.get(idx++));
		var upd = assertRequestUpdate(500, sgn.getId(), null, exe.getEnd(), end, HttpRequestUpdate.class, traces.get(idx)); // <== actuellement INT_ERROR
		assertEquals("text/plain", upd.getContentType()); // <== actuellement null
	}

	/** annulation AVANT réception de la réponse => WebClientFilter.doOnCancel */
	@Test
	void test_http_call_cancel_before_response() {
		server.enqueue(new MockResponse().setResponseCode(500).setBody("not OK").setHeadersDelay(2, SECONDS));
		var url = server.url("/api").toString();

		var start = now();
		assertThrows(Exception.class, ()-> client.get().uri(url).retrieve().toEntity(String.class)
				.timeout(ofMillis(200)) //TimeoutException => cancel upstream
				.block());
		var end = now();

		var traces = getTraces();
		assertEquals(5, traces.size()); //signal, INITIALIZATION, EXECUTION, exception, update
		var idx = 0;
		var sgn = assertRequestSignal("http", server.getHostName(), server.getPort(), null, start, HttpRequestSignal.class, traces.get(idx++));
		var ini = assertRequestStage(INITIALIZATION.name(), null, sgn.getId(), idx, null, sgn.getStart(), HttpRequestStage.class, traces.get(idx++));
		var exe = assertRequestStage(EXECUTION.name(), null, sgn.getId(), idx, null, ini.getEnd(), HttpRequestStage.class, traces.get(idx++));
		assertExceptionTrace(exe.getOrder(), sgn.getId(), traces.get(idx++));
		assertRequestUpdate(CNX_ABORTED, sgn.getId(), null, exe.getEnd(), end, HttpRequestUpdate.class, traces.get(idx));
	}

	/** annulation APRÈS réception des headers (500), pendant la lecture du body => DataBufferCaptor.doOnCancel */
	@Test
	void test_http_call_500_cancel_during_body() {
		server.enqueue(new MockResponse().setResponseCode(500)
				.setHeader("Content-Type", "text/plain")
				.setBody("not OK").setBodyDelay(2, SECONDS));
		var url = server.url("/api").toString();

		var start = now();
		assertThrows(Exception.class, ()-> client.get().uri(url).header(WebUtils.TRACE_ID_HEADER, UUID.randomUUID().toString())
				.exchangeToMono(r-> r.bodyToMono(String.class).timeout(ofMillis(200)))
				.block());
		var end = now();

		var traces = getTraces();
		assertEquals(6, traces.size()); //signal, INITIALIZATION, EXECUTION, TRANSMISSION, exception, update
		var idx = 0;
		var sgn = assertRequestSignal("http", server.getHostName(), server.getPort(), null, start, HttpRequestSignal.class, traces.get(idx++));
		var ini = assertRequestStage(INITIALIZATION.name(), null, sgn.getId(), idx, null, sgn.getStart(), HttpRequestStage.class, traces.get(idx++));
		var exe = assertRequestStage(EXECUTION.name(), null, sgn.getId(), idx, null, ini.getEnd(), HttpRequestStage.class, traces.get(idx++));
		var trs = assertRequestStage(TRANSMISSION.name(), null, sgn.getId(), idx, null, exe.getEnd(), HttpRequestStage.class, traces.get(idx++));
		assertExceptionTrace(trs.getOrder(), sgn.getId(), traces.get(idx++));
		var upd = assertRequestUpdate(500, sgn.getId(), null, trs.getEnd(), end, HttpRequestUpdate.class, traces.get(idx)); //status HTTP conservé
		assertEquals("text/plain", upd.getContentType());
	}

	HttpRequestUpdate assertRequestTraces(int status, Instant beforeStart, Instant afterEnd, String body, List<EventTrace> traces) {
		assertEquals(5, traces.size(), ()-> "expected [signal, INITIALIZATION, EXECUTION, TRANSMISSION, update] but was " + names(traces));
		var idx = 0;
		var sgn = assertRequestSignal("http", server.getHostName(), server.getPort(), null, beforeStart, HttpRequestSignal.class, traces.get(idx++));
		var ini = assertRequestStage(INITIALIZATION.name(), null, sgn.getId(), idx, null, sgn.getStart(), HttpRequestStage.class, traces.get(idx++));
		var exe = assertRequestStage(EXECUTION.name(), null, sgn.getId(), idx, null, ini.getEnd(), HttpRequestStage.class, traces.get(idx++));
		var trs = assertRequestStage(TRANSMISSION.name(), null, sgn.getId(), idx, null, exe.getEnd(), HttpRequestStage.class, traces.get(idx++));
		var upd = assertRequestUpdate(status, sgn.getId(), null, trs.getEnd(), afterEnd, HttpRequestUpdate.class, traces.get(idx));
		assertTrue(upd.isLinked() == false);
		if(status >= 400) { //retains body content for error response only
			assertEquals(body, upd.getBodyContent());
		}
		assertEquals(body.length(), upd.getDataSize());
		return upd;
	}

	static String names(List<EventTrace> traces) {
		return traces.stream().map(t-> t instanceof HttpRequestStage s ? s.getName() : t.getClass().getSimpleName()).toList().toString();
	}

	static void dump(List<EventTrace> traces) {
		System.out.println("---- traces (" + traces.size() + ") ----");
		for(var t : traces) {
			if(t instanceof HttpRequestStage s) {
				System.out.println("  STAGE  #" + s.getOrder() + " " + s.getName() + " [" + s.getStart() + " -> " + s.getEnd() + "]");
			}
			else if(t instanceof HttpRequestUpdate u) {
				System.out.println("  UPDATE status=" + u.getStatus() + " contentType=" + u.getContentType() + " size=" + u.getDataSize() + " body=" + u.getBodyContent() + " end=" + u.getEnd());
			}
			else {
				System.out.println("  " + t.getClass().getSimpleName() + " " + t);
			}
		}
	}
}
