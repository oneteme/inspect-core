package org.usf.inspect.web.httpclient;

import static java.time.Duration.ofMillis;
import static java.time.Instant.now;
import static java.util.Objects.isNull;
import static java.util.Objects.nonNull;
import static org.junit.Assert.assertNull;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.usf.inspect.HttpAction.EXECUTION;
import static org.usf.inspect.HttpAction.TRANSMISSION;
import static org.usf.inspect.core.DualEventTracer.APP_ERROR;
import static org.usf.inspect.core.DualEventTracer.CNX_ERROR;
import static org.usf.inspect.core.DualEventTracer.CNX_REFUSED;
import static org.usf.inspect.core.DualEventTracer.CNX_SSL_ERROR;
import static org.usf.inspect.core.DualEventTracer.CNX_UNKNOWN_HOST;
import static org.usf.inspect.core.TestTraceHub.getTraces;
import static org.usf.inspect.core.TraceAssertions.assertChronologicalTraces;
import static org.usf.inspect.core.TraceAssertions.assertExceptionTrace;
import static org.usf.inspect.core.TraceAssertions.assertRequestSignal;
import static org.usf.inspect.core.TraceAssertions.assertRequestStage;
import static org.usf.inspect.core.TraceAssertions.assertRequestUpdate;

import java.io.IOException;
import java.net.URI;
import java.util.List;

import javax.net.ssl.SSLContext;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.usf.inspect.EntrySource;
import org.usf.inspect.EventTrace;
import org.usf.inspect.HttpRequestSignal;
import org.usf.inspect.HttpRequestStage;
import org.usf.inspect.HttpRequestUpdate;
import org.usf.inspect.core.TestTraceHub;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.SocketPolicy;

/**
 * 
 * @author u$f
 *
 */
@ExtendWith(TestTraceHub.class)
class HttpRequestInterceptorTest {
	
	private final MockWebServer server = new MockWebServer();
	
	private final RestTemplate template = new RestTemplateBuilder()
			.interceptors(new HttpRequestInterceptor())
			.connectTimeout(ofMillis(100))
			.readTimeout(ofMillis(50))
			.build();

    @BeforeEach
    void setUp() throws IOException {
        server.start();
    }

    @AfterEach
    void tearDown() throws IOException {
    	server.close();
    }

	@ParameterizedTest
	@EntrySource({
		"scheme=htpp,status=" + APP_ERROR,
		"host=web.invalid,status=" + CNX_UNKNOWN_HOST,
		"port=1234,status=" + CNX_REFUSED
	})
    void test_connection_failure(int status, String scheme, String host, Integer port) {
        testConnectError(status, buildUrl(scheme, host, port));
    }
	
	@ParameterizedTest
	@EntrySource({
//		"policy=NO_RESPONSE,status=" + CNX_ERROR,
		"policy=DISCONNECT_AT_START,status=" + CNX_ERROR,
		"policy=DISCONNECT_AFTER_REQUEST,status=" + CNX_ERROR,
	})
    void test_connection_failure(int status, SocketPolicy policy) {
        server.enqueue(new MockResponse().setSocketPolicy(policy));
        testConnectError(status, server.url("/").toString());
    }
        
    @Test
 	void test_connection_ssl() throws Exception {
    	var sslContext = SSLContext.getInstance("TLS");
    	sslContext.init(null, null, null);
		try(var secureServer = new MockWebServer()) {
	        secureServer.useHttps(sslContext.getSocketFactory(), false);
//			secureServer.start();
			testConnectError(CNX_SSL_ERROR, buildUrl("https", secureServer.getHostName(), secureServer.getPort()));
		}
 	}

    void testConnectError(int status, String url) {
    	
    	var before = now();
        assertThrows(RestClientException.class, ()-> template.getForEntity(url, String.class));
        var after = now();
        
        assertConnectionFailedTraces(status, URI.create(url), getTraces());
		assertChronologicalTraces(before, after, getTraces());
    }
    
  	static void assertConnectionFailedTraces(int status, URI uri, List<EventTrace> traces){
  		assertEquals(4, traces.size());
  		var idx = 0;
  		var sgn = assertRequestSignal(uri.getScheme(),  uri.getHost(), uri.getPort(), null, HttpRequestSignal.class, traces.get(idx++));
  		assertRequestStage(EXECUTION.name(), null, idx, null, sgn.getId(), HttpRequestStage.class, traces.get(idx++));
  		assertExceptionTrace(idx-1, sgn.getId(), traces.get(idx++));
  		assertRequestUpdate(status, null, sgn.getId(), HttpRequestUpdate.class, traces.get(idx));
  	}
    
    @ParameterizedTest
    @ValueSource(ints = {200, 201, 202}) //TODO 204 no content 
    void test_http_call(int status) {
        server.enqueue(new MockResponse().setResponseCode(status).setBody("OK"));
        
        var before = now();
        assertDoesNotThrow(()-> template.getForEntity(server.url("/api").toString(), String.class));
        var after = now();
        
        assertRequestTraces(status, 2, null, getTraces());
		assertChronologicalTraces(before, after, getTraces());
    }
    
    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 404, 409, 502, 503, 504}) //TODO 407 : ResourceAccessException vs ProtocolException
    void test_http_call2(int status) {
        server.enqueue(new MockResponse().setResponseCode(status).setBody("not OK"));
        
        var before = now();
        assertThrows(RestClientException.class, ()-> template.getForEntity(server.url("/api").toString(), String.class));
        var after = now();
        
        assertRequestTraces(status, 6, "not OK", getTraces());
		assertChronologicalTraces(before, after, getTraces());
    }
    
	void assertRequestTraces(int status, int contentLenth, String body, List<EventTrace> traces){
		assertEquals(4, traces.size());
		var idx = 0;
		var sgn = assertRequestSignal("http", server.getHostName(), server.getPort(), null, HttpRequestSignal.class, traces.get(idx++));
		assertRequestStage(EXECUTION.name(), null, idx, null, sgn.getId(), HttpRequestStage.class, traces.get(idx++));
		assertRequestStage(TRANSMISSION.name(), null, idx, null, sgn.getId(), HttpRequestStage.class, traces.get(idx++));		
		var upd = assertRequestUpdate(status, null, sgn.getId(), HttpRequestUpdate.class, traces.get(idx));
		assertEquals(contentLenth, upd.getDataSize());	
		if(nonNull(body)) {
			assertEquals(body, upd.getBodyContent());
		}
		else {
			assertNull(upd.getBodyContent());
		}
	}

    String buildUrl(String scheme, String host, Integer port) {
		if(isNull(scheme)) {
			scheme = "http";
		}
		if(isNull(host)) {
			host = server.getHostName();
		}
		return scheme + "://" + host + (nonNull(port) ? ":" + port : "") + "/";
    }
}
