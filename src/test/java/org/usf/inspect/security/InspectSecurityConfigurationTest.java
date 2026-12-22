package org.usf.inspect.security;

import static java.lang.Thread.currentThread;
import static java.time.Instant.now;
import static java.util.Collections.emptyList;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.usf.inspect.Helper.formatLocation;
import static org.usf.inspect.LocalRequestType.EXEC;
import static org.usf.inspect.core.DualEventTracer.APP_ERROR;
import static org.usf.inspect.core.DualEventTracer.SUCCESS;
import static org.usf.inspect.core.SessionContextManager.clearContext;
import static org.usf.inspect.core.SessionContextManager.setActiveContext;
import static org.usf.inspect.core.TestTraceHub.getTraces;
import static org.usf.inspect.core.TraceAssertions.assertExceptionTrace;
import static org.usf.inspect.core.TraceAssertions.assertRequestUpdate;
import static org.usf.inspect.security.InspectSecurityConfiguration.configureProviderManager;
import static org.usf.inspect.security.InspectSecurityConfiguration.wrap;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.ProviderNotFoundException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.usf.inspect.EventTrace;
import org.usf.inspect.LocalRequestSignal;
import org.usf.inspect.LocalRequestUpdate;
import org.usf.inspect.MainSessionUpdate;
import org.usf.inspect.SessionMaskUpdate;
import org.usf.inspect.core.TestTraceHub;

/**
 * 
 * @author u$f
 *
 */
@ExtendWith(TestTraceHub.class)
class InspectSecurityConfigurationTest {
	
	private static final String BEAN_NAME = "authenticationManager";
	private static final String USER = "u$f";
	
	private final Authentication token = UsernamePasswordAuthenticationToken.unauthenticated(USER, "secretpassword");
	private final Authentication authenticated = UsernamePasswordAuthenticationToken.authenticated(USER, null, emptyList());

	@Test
	void should_wrap_provider_manager_bean() {
		var mng = new ProviderManager(successProvider());
		
		var bean = configureProviderManager().postProcessAfterInitialization(mng, BEAN_NAME);
		
		assertNotSame(mng, bean);
		assertInstanceOf(ProviderManager.class, bean);
		assertTrue(getTraces().isEmpty());
	}

	@Test
	void should_not_wrap_bean_of_other_type() {
		var provider = successProvider();
		var other = new Object();
		var processor = configureProviderManager();
		
		assertSame(provider, processor.postProcessAfterInitialization(provider, "authenticationProvider"));
		assertSame(other, processor.postProcessAfterInitialization(other, "other"));
		assertTrue(getTraces().isEmpty());
	}

	@Test
	void should_authenticate_and_emit_success_traces() {
		var mng = wrap(new ProviderManager(successProvider()), BEAN_NAME);
		
		var start = now();
		var res = assertDoesNotThrow(()-> mng.authenticate(token));
		var end = now();
		
		assertTrue(res.isAuthenticated());
		assertEquals(USER, res.getName());
		assertEquals(2, getTraces().size());
		var sgn = assertLocalRequestSignal(null, start, getTraces().get(0));
		assertRequestUpdate(SUCCESS, sgn.getId(), null, sgn.getStart(), end, LocalRequestUpdate.class, getTraces().get(1));
	}

	@Test
	void should_link_request_to_active_session() {
		var mng = wrap(new ProviderManager(successProvider()), BEAN_NAME);
		var session = new MainSessionUpdate(randomUUID());
		setActiveContext(session);
		try {
			var start = now();
			assertDoesNotThrow(()-> mng.authenticate(token));
			var end = now();
			
			assertEquals(3, getTraces().size());
			assertInstanceOf(SessionMaskUpdate.class, getTraces().get(0));
			var sgn = assertLocalRequestSignal(session.getId(), start, getTraces().get(1));
			assertRequestUpdate(SUCCESS, sgn.getId(), null, sgn.getStart(), end, LocalRequestUpdate.class, getTraces().get(2));
		}
		finally {
			clearContext(session);
		}
	}

	@Test
	void should_not_expose_principal_in_traces() {
		var mng = wrap(new ProviderManager(successProvider()), BEAN_NAME);
		
		assertDoesNotThrow(()-> mng.authenticate(token));
		
		var sgn = assertInstanceOf(LocalRequestSignal.class, getTraces().get(0));
		assertNull(sgn.getUser());
		assertFalse(sgn.getName().contains(USER));
		assertFalse(sgn.getLocation().contains(USER));
	}

	@Test
	void should_rethrow_and_emit_error_traces_when_credentials_are_rejected() {
		var exp = new BadCredentialsException("bad credentials");
		var provider = mock(AuthenticationProvider.class);
		when(provider.supports(any())).thenReturn(true);
		when(provider.authenticate(any())).thenThrow(exp);
		var mng = wrap(new ProviderManager(provider), BEAN_NAME);
		
		var start = now();
		var thrw = assertThrows(BadCredentialsException.class, ()-> mng.authenticate(token));
		var end = now();
		
		assertSame(exp, thrw);
		assertFailureTraces(BadCredentialsException.class, start, end);
	}

	@Test
	void should_rethrow_and_emit_error_traces_when_no_provider_supports_token() {
		var provider = mock(AuthenticationProvider.class);
		when(provider.supports(any())).thenReturn(false);
		var mng = wrap(new ProviderManager(provider), BEAN_NAME);
		
		var start = now();
		assertThrows(ProviderNotFoundException.class, ()-> mng.authenticate(token));
		var end = now();
		
		assertFailureTraces(ProviderNotFoundException.class, start, end);
	}

	@Test
	void should_wrap_and_authenticate_through_parent_when_manager_has_no_provider() {
		var parent = new ProviderManager(successProvider());
		var mng = assertDoesNotThrow(()-> wrap(new ProviderManager(emptyList(), parent), BEAN_NAME));
		
		var start = now();
		var res = assertDoesNotThrow(()-> mng.authenticate(token));
		var end = now();
		
		assertTrue(res.isAuthenticated());
		assertEquals(USER, res.getName());
		assertEquals(2, getTraces().size());
		var sgn = assertLocalRequestSignal(null, start, getTraces().get(0));
		assertRequestUpdate(SUCCESS, sgn.getId(), null, sgn.getStart(), end, LocalRequestUpdate.class, getTraces().get(1));
	}

	@Test
	void should_expose_providers_of_wrapped_manager() {
		var mng = new ProviderManager(successProvider());
		
		assertEquals(mng.getProviders(), wrap(mng, BEAN_NAME).getProviders());
	}

	@Test
	void should_forward_configuration_to_wrapped_manager() {
		var mng = new ProviderManager(successProvider());
		var wrapped = wrap(mng, BEAN_NAME);
		assertTrue(wrapped.isEraseCredentialsAfterAuthentication());
		
		wrapped.setEraseCredentialsAfterAuthentication(false);
		
		assertFalse(mng.isEraseCredentialsAfterAuthentication());
		assertFalse(wrapped.isEraseCredentialsAfterAuthentication());
	}

	@Test
	void should_emit_independent_traces_for_each_authentication() {
		var mng = wrap(new ProviderManager(successProvider()), BEAN_NAME);
		
		assertDoesNotThrow(()-> mng.authenticate(token));
		assertDoesNotThrow(()-> mng.authenticate(token));
		
		assertEquals(4, getTraces().size());
		var sgn1 = assertInstanceOf(LocalRequestSignal.class, getTraces().get(0));
		var upd1 = assertInstanceOf(LocalRequestUpdate.class, getTraces().get(1));
		var sgn2 = assertInstanceOf(LocalRequestSignal.class, getTraces().get(2));
		var upd2 = assertInstanceOf(LocalRequestUpdate.class, getTraces().get(3));
		assertEquals(sgn1.getId(), upd1.getId());
		assertEquals(sgn2.getId(), upd2.getId());
		assertFalse(sgn1.getId().equals(sgn2.getId()));
	}
	
	void assertFailureTraces(Class<? extends Exception> type, Instant beforeStart, Instant afterEnd) {
		assertEquals(3, getTraces().size());
		var sgn = assertLocalRequestSignal(null, beforeStart, getTraces().get(0));
		var upd = assertRequestUpdate(APP_ERROR, sgn.getId(), null, sgn.getStart(), afterEnd, LocalRequestUpdate.class, getTraces().get(2));
		var exc = assertExceptionTrace(upd.getEnd().toEpochMilli(), sgn.getId(), getTraces().get(1));
		assertEquals(type.getName(), exc.getType());
	}
	
	static LocalRequestSignal assertLocalRequestSignal(UUID sessionId, Instant beforeStart, EventTrace trace) {
		var sgn = assertInstanceOf(LocalRequestSignal.class, trace);
		assertNotNull(sgn.getId());
		assertEquals(sessionId, sgn.getSessionId());
		assertTrue(sgn.getStart().compareTo(beforeStart) >= 0);
		assertEquals(currentThread().getName(), sgn.getThreadName());
		assertEquals("authenticate", sgn.getName());
		assertEquals(EXEC.name(), sgn.getType());
		assertEquals(formatLocation(ProviderManager.class.getName(), "authenticate"), sgn.getLocation());
		assertNull(sgn.getUser());
		return sgn;
	}
	
	AuthenticationProvider successProvider() {
		var provider = mock(AuthenticationProvider.class);
		when(provider.supports(any())).thenReturn(true);
		when(provider.authenticate(any())).thenReturn(authenticated);
		return provider;
	}
}
