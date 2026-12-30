package org.usf.inspect.core;

import static java.lang.Thread.currentThread;
import static java.time.Duration.between;
import static java.time.Instant.ofEpochMilli;
import static java.util.Objects.isNull;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.usf.inspect.AbstractRemoteRequestSignal;
import org.usf.inspect.AbstractRequestSignal;
import org.usf.inspect.AbstractRequestUpdate;
import org.usf.inspect.AbstractStage;
import org.usf.inspect.EventTrace;
import org.usf.inspect.ExceptionTrace;
import org.usf.inspect.SessionEvent;
import org.usf.inspect.StagePayload;
import org.usf.inspect.TimedTrace;
import org.usf.inspect.TraceSignal;
import org.usf.inspect.TraceUpdate;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 
 * @author u$f
 *
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TraceAssertions {
	
	public static <T extends AbstractRemoteRequestSignal> T assertRequestSignal(String scheme, String host, int port, String user, Class<T> type, EventTrace trace){
  		var sgn = assertInstanceOf(type, trace, "trace should be of type " + type.getSimpleName());
		assertRequestSignal(scheme, host, port, user, sgn);
		return sgn;
	}
	
	public static void assertRequestSignal(String scheme, String host, int port, String user, AbstractRemoteRequestSignal signal){
		assertNotNull(signal.getId(), "signal id should not be null");
		assertNull(signal.getSessionId(), "session id should be null"); //no active session
		assertNotNull(signal.getStart(), "start instant should not be null");
		assertEquals(currentThread().getName(), signal.getThreadName(), "thread name should be current thread name");
		assertEquals(scheme, signal.getProtocol(), "protocol should match");
		assertEquals(host, signal.getHost(), "host should match");
		assertEquals(port, signal.getPort(), "port should match");
		assertEquals(user, signal.getUser(), "user should match");
	}

	public static <T extends AbstractRequestUpdate> T assertRequestUpdate(int status, String command, UUID id, Class<T> type, EventTrace trace){
		var upd = assertInstanceOf(type, trace, "trace should be of type " + type.getSimpleName());
		assertRequestUpdate(status, command, id, upd);
		return upd;
	}
	
	public static void assertRequestUpdate(int status, String command, UUID id, AbstractRequestUpdate update){
		assertEquals(id, update.getId(), "update id should match");
		assertEquals(command, update.getCommand(), "update command should match");
		assertEquals(status, update.getStatus(), "update status should match");
		assertNotNull(update.getEnd(), "update end instant should not be null");
	}
	
	public static ExceptionTrace assertExceptionTrace(long offset, UUID id, EventTrace trace) {
		var exp = assertInstanceOf(ExceptionTrace.class, trace, "trace should be of type ExceptionTrace");
		assertExceptionTrace(offset, id, exp);
		return exp;
	}

	public static void assertExceptionTrace(long offset, UUID id, ExceptionTrace ex) {
		assertNotNull(ex.getType(), "exception type should not be null");
		assertNotNull(ex.getMessage(), "exception message should not be null");
		assertNull(ex.getStackTraceRows(), "exception stack trace should be null");
		assertNull(ex.getCause(), "exception cause should be null");
		//traceType
		assertEquals(ex.getTraceId(), id, "trace id should match");
		assertEquals(offset, ex.getOffset(), "trace offset should match");
	}

	public static <T extends AbstractStage> T assertRequestStage(String action, String cmd, int offset, StagePayload ps, UUID reqId, Class<T> type, EventTrace trace){
		var stg = assertInstanceOf(type, trace, "trace should be of type " + type.getSimpleName());
		assertRequestStage(action, cmd, offset, ps, reqId, stg);
		return stg;
	}
	
	public static void assertRequestStage(String action, String cmd, int offset, StagePayload ps, UUID reqId, AbstractStage stage){
		assertEquals(action, stage.getName(), "stage name should match");
		assertNotNull(stage.getStart(), "stage start instant should not be null");
		assertNotNull(stage.getEnd(), "stage end instant should not be null");
		assertEquals(cmd, stage.getCommand(), "stage command should match");
		assertEquals(offset, stage.getOrder(), "stage order should match");
		assertEquals(reqId, stage.getRequestId(), "stage request id should match");
		if(isNull(ps)) {
			assertNull(stage.getPayload(), "stage payload should be null");
		}
		else {
			assertNotNull(stage.getPayload(), "stage payload should not be null");
			assertArrayEquals(ps.getArgs(), stage.getPayload().getArgs(), "stage payload args should match");
			assertArrayEquals(ps.getCount(), stage.getPayload().getCount(), "stage payload count should match");
		}
	}
	
	public static void assertChronologicalTraces(Instant beforeStart, Instant afterEnd, List<EventTrace> traces) {
		var prv = beforeStart;
		if(!traces.isEmpty()) {
			var order = 0;
			var sgn = assertInstanceOf(AbstractRequestSignal.class, traces.get(0));
			assertTrue(prv.compareTo(sgn.getStart()) <= 0, "signal start should be after beforeStart");
			prv = sgn.getStart();
			for(var i=1; i<traces.size()-1; i++) {
				var trace = traces.get(i);
				if(trace instanceof AbstractStage stg) {
					assertTrue(prv.compareTo(stg.getStart()) <= 0, "stage start should be after previous end");
					assertTrue(stg.getStart().compareTo(stg.getEnd()) <= 0, "stage end should be after stage start");
					assertEquals(stg.getOrder(), ++order, "stage order should be sequential");
					prv = stg.getEnd();
				}
				else if(trace instanceof SessionEvent evt) {
					assertTrue(prv.compareTo(evt.getInstant()) <= 0, "session event instant should be after previous end");
					prv = evt.getInstant();
				}
			}
			var upd = assertInstanceOf(AbstractRequestUpdate.class, traces.get(traces.size()-1));
			assertTrue(afterEnd.compareTo(upd.getEnd())>=0, "update end should be before afterEnd");
		}
	}
	
	public static void assertPerformance(int milli, List<EventTrace> trace) {
		assertTrue(trace.size() >= 2);
		var sgn = assertInstanceOf(TraceSignal.class, trace.get(0));
		var elp = 0;
		for(var i=1; i<trace.size()-1; i++) {
			var trc = trace.get(i);
			if(trc instanceof TimedTrace stg) {
				elp += between(stg.getStart(), stg.getEnd()).toNanos();
			}
		}
		var upd = assertInstanceOf(TraceUpdate.class, trace.get(trace.size()-1));
		try {
			assertTrue(between(sgn.getStart(), upd.getEnd()).minusNanos(elp).toMillis() < milli);
		}
		catch (AssertionError e) {
			debugTraces(trace);
			throw e;
		}
	}

	public static void debugTraces(List<EventTrace> trace) {
		var sgn = assertInstanceOf(AbstractRequestSignal.class, trace.get(0));
		System.out.println(sgn);
		var prv = sgn.getStart();
		for(var i=1; i<trace.size()-1; i++) {
			var trc = trace.get(i);
			if(trc instanceof TimedTrace stg) {
				System.out.println(" | +%2s".formatted(between(prv, stg.getStart()).toMillis()) + "ms => " + stg);
				prv = stg.getEnd();
			}
			if(trc instanceof ExceptionTrace exp && exp.getTraceType() < 10) {
				var at = ofEpochMilli(exp.getOffset());
				System.out.println(" | +%2s".formatted(between(prv, at).toMillis()) + "ms => " + exp);
				prv = at;
			}
		}
		var upd = assertInstanceOf(AbstractRequestUpdate.class, trace.get(trace.size()-1));
		System.out.println(" | +%2s".formatted(between(prv, upd.getEnd()).toMillis()) + "ms => " + upd);
	}
	
	
	@Deprecated
	public static <T extends AbstractRemoteRequestSignal> T assertRequestSignal(String scheme, String host, int port, String user, Instant beforeStart, Class<T> type, EventTrace trace){
  		var sgn = assertInstanceOf(type, trace);
		assertRequestSignal(scheme, host, port, user, beforeStart, sgn);
		return sgn;
	}
	
	public static void assertRequestSignal(String scheme, String host, int port, String user, Instant beforeStart, AbstractRemoteRequestSignal signal){
		assertNotNull(signal.getId());
		assertNull(signal.getSessionId()); //no active session
		assertTrue(signal.getStart().compareTo(beforeStart) >= 0);
		assertEquals(currentThread().getName(), signal.getThreadName()); 
		
		assertEquals(scheme, signal.getProtocol());
		assertEquals(host, signal.getHost());
		assertEquals(port, signal.getPort());
		assertEquals(user, signal.getUser());
	}

	@Deprecated
	public static <T extends AbstractStage> T assertRequestStage(String action, String cmd, UUID reqId, int offset, StagePayload ps, Instant prvStageEnd, Class<T> type, EventTrace trace){
		var stg = assertInstanceOf(type, trace);
		assertRequestStage(action, cmd, reqId, offset, ps, prvStageEnd, stg);
		return stg;
	}

	@Deprecated
	public static void assertRequestStage(String action, String cmd, UUID reqId, int offset, StagePayload ps, Instant prvStageEnd, AbstractStage stage){
		assertEquals(action, stage.getName());
		assertTrue(stage.getStart().compareTo(prvStageEnd) >= 0);
		assertTrue(stage.getEnd().compareTo(stage.getStart()) >= 0);
		assertEquals(cmd, stage.getCommand());
		assertEquals(reqId, stage.getRequestId());
		assertEquals(offset, stage.getOrder());
		if(isNull(ps)) {
			assertNull(stage.getPayload());
		}
		else {
			assertNotNull(stage.getPayload());
			assertArrayEquals(ps.getArgs(), stage.getPayload().getArgs());
			assertArrayEquals(ps.getCount(), stage.getPayload().getCount());
		}
	}

	@Deprecated
	public static <T extends AbstractRequestUpdate> T assertRequestUpdate(int status, UUID id, String command, Instant lastStageEnd, Instant afterEnd, Class<T> type, EventTrace trace){
		var upd = assertInstanceOf(type, trace);
		assertRequestUpdate(status, id, command, lastStageEnd, afterEnd, upd);
		return upd;
	}

	@Deprecated
	public static void assertRequestUpdate(int status, UUID id, String command, Instant lastStageEnd, Instant afterEnd, AbstractRequestUpdate update){
		assertEquals(id, update.getId());
		assertEquals(command, update.getCommand());
		assertEquals(status, update.getStatus());
		assertTrue(update.getEnd().compareTo(lastStageEnd) >= 0);
		assertTrue(update.getEnd().compareTo(afterEnd) <= 0);
	}
}
