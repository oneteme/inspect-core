package org.usf.inspect.core;

import static java.util.Objects.isNull;
import static java.util.Objects.nonNull;
import static java.util.Objects.requireNonNullElseGet;
import static java.util.UUID.randomUUID;
import static org.usf.inspect.Helper.threadName;
import static org.usf.inspect.SessionEventMask.EVENT;
import static org.usf.inspect.SessionEventMask.FTP;
import static org.usf.inspect.SessionEventMask.JDBC;
import static org.usf.inspect.SessionEventMask.LDAP;
import static org.usf.inspect.SessionEventMask.LOCAL;
import static org.usf.inspect.SessionEventMask.REST;
import static org.usf.inspect.SessionEventMask.SMTP;
import static org.usf.inspect.core.Constants.INSPECT_THREAD_PREFIX;
import static org.usf.inspect.core.Constants.REPORTER;

import java.time.Instant;
import java.util.UUID;

import org.usf.inspect.AbstractSessionUpdate;
import org.usf.inspect.DatabaseRequestSignal;
import org.usf.inspect.DirectoryRequestSignal;
import org.usf.inspect.FtpRequestSignal;
import org.usf.inspect.HttpRequestSignal;
import org.usf.inspect.HttpSessionSignal;
import org.usf.inspect.LocalRequestSignal;
import org.usf.inspect.LocalRequestType;
import org.usf.inspect.MailRequestSignal;
import org.usf.inspect.MainSessionSignal;
import org.usf.inspect.MainSessionType;
import org.usf.inspect.SessionEvent;
import org.usf.inspect.SessionEventMask;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 
 * @author u$f
 *
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SessionContextManager {

	private static final ThreadLocal<SessionContext> localContext = new ThreadLocal<>(); //replaceable ScopedValue in Java 25 
	private static SessionContext startupContext; //avoid ThreadLocal for startup context
    
	private static final ContextPropagator NO_CONTEXT_PROPAGATOR = ()->{};
	
	public static ContextPropagator contextPropagator(SessionContext ctx, String action) {
		if(!assertActiveContext(ctx, action)) {
			return NO_CONTEXT_PROPAGATOR;
		}
    	var prv = currentContext();
    	if(ctx != prv) {
    		localContext.set(ctx);
		}
    	return ()-> {
    		if(prv != ctx) {
    			if(nonNull(prv)) {
    	    		localContext.set(prv);
    			}
    			else {
    				localContext.remove();
    			}
    		}
    	};
    }
	
	public static SessionContext currentContext() {
		var ctx = localContext.get();
		if(isNull(ctx)) {
			var tn = threadName();
			if(nonNull(startupContext) && (isNull(startupContext.getSession().getEnd()) || "main".equals(tn))) {
				ctx = startupContext;
			}
		}
		return ctx;
	}
	
	static void setActiveContext(AbstractSessionUpdate session, boolean startup) {
		if(startup) {
			if(isNull(session) || nonNull(session.getEnd())) {
				REPORTER.warn("SessionContextManager.setActiveContext: startup session context is null or already completed");
			}
			else if(isNull(startupContext)) {
				startupContext = new SessionContext(session, startup);
			}
			else if(startupContext.getSession() == session) {
				REPORTER.warn("SessionContextManager.setActiveContext: startup context already set for session {}", 
						session.getId());
			}
			else {
				REPORTER.warn("SessionContextManager.setActiveContext: cannot override startup context {} with {}", 
						startupContext.getSession().getId(), session.getId());
			}
		}
		else {
			setActiveContext(session);
		}
	}

	public static void setActiveContext(AbstractSessionUpdate session) {
		if(isNull(session) || nonNull(session.getEnd())) {
			REPORTER.warn("SessionContextManager.setActiveContext: session context is null or already completed");
		}
		else {
			var ctx = localContext.get();
			if(isNull(ctx)) {
				localContext.set(new SessionContext(session, false));
			}
			else if(ctx.getSession() != session) {
				if(!ctx.isFullyCompleted()) {
					REPORTER.warn("SessionContextManager.setActiveContext: current context is not completed {} and will be overridden with {}",
							ctx.getSession().getId(), session.getId());
				}
				localContext.set(new SessionContext(session, false));
			}// else same context session
		}
	}

	public static void setActiveContext(SessionContext ctx) {
		if(isNull(ctx)) {
			REPORTER.warn("SessionContextManager.setActiveContext: session context is null");
		}
		else if(!ctx.isStartup() && ctx.isFullyCompleted()) {
			REPORTER.warn("SessionContextManager.setActiveContext: session context is already completed");
		}
		else {
			var prv = localContext.get();
			if(prv != ctx) {
				if(nonNull(prv) && !prv.isFullyCompleted()) {
					REPORTER.warn("SessionContextManager.setActiveContext: current context {} will be overridden with {}",
							prv.getSession().getId(), ctx.getSession().getId());
				}
				localContext.set(ctx);
			}
		}
	}
	
	static SessionContext clearContext(AbstractSessionUpdate session, boolean startup) {
		if(startup) {
			if(isNull(session)) {
				REPORTER.warn("SessionContextManager.clearContext: session cannot be null");
				return null;
			}
			var ctx = startupContext;
			if(isNull(ctx)) {
				REPORTER.warn("SessionContextManager.clearContext: startup context is null");
			}
			else if(ctx.getSession() == session) {
//				startupContext = null //keep startup context for main thread
				return ctx;
			}
			else {
				REPORTER.warn("SessionContextManager.clearContext: cannot clear startup context {} with {}", 
						ctx.getSession().getId(), session.getId());
			}
			return null;
		}
		return clearContext(session);
	}
	
	public static SessionContext clearContext(AbstractSessionUpdate session) {
		if(isNull(session)) {
			REPORTER.warn("SessionContextManager.clearContext: session cannot be null");
			return null;
		}
		var ctx = localContext.get();
		if(isNull(ctx)) {
			REPORTER.warn("SessionContextManager.clearContext: session context is null");
		}
		else if(ctx.getSession() == session) {
			localContext.remove();  //even if !complete
			return ctx;
		}
		else {
			REPORTER.warn("SessionContextManager.clearContext: cannot clear context {} with {}", 
					ctx.getSession().getId(), session.getId());
		}
		return null;
	}

	public static HttpSessionSignal createHttpSession(Instant start, UUID uuid) { // HttpRequest.id
		var sgn = new HttpSessionSignal(requireNonNullElseGet(uuid, SessionContextManager::nextId), start, threadName());
		sgn.setLinked(nonNull(uuid));
		return sgn;
	}
	
	public static MainSessionSignal createMainSession(Instant start, MainSessionType type) {
		return new MainSessionSignal(nextId(), start, threadName(), type.name());
	}
	
	public static LocalRequestSignal createLocalRequest(Instant start, LocalRequestType type) {
		var sid = requireSessionIdFor(LOCAL, "SessionContextManager.createLocalRequest");
		return new LocalRequestSignal(nextId(), sid, start, threadName(), type.name());
	}
	
	public static DatabaseRequestSignal createDatabaseSignal(Instant start) {
		var sid = requireSessionIdFor(JDBC, "SessionContextManager.createDatabaseSignal");
		return new DatabaseRequestSignal(nextId(), sid, start, threadName());
	}
	
	public static HttpRequestSignal createHttpRequest(Instant start, UUID rid) {
		var sid = requireSessionIdFor(REST, "SessionContextManager.createHttpRequest");
		return new HttpRequestSignal(rid, sid, start, threadName());
	}

	public static FtpRequestSignal createFtpSignal(Instant start) {
		var sid = requireSessionIdFor(FTP, "SessionContextManager.createFtpSignal");
		return new FtpRequestSignal(nextId(), sid, start, threadName());
	}
	
	public static MailRequestSignal createMailSignal(Instant start) {
		var sid = requireSessionIdFor(SMTP, "SessionContextManager.createMailSignal");
		return new MailRequestSignal(nextId(), sid, start, threadName());
	}

	public static DirectoryRequestSignal createNamingSignal(Instant start) {
		var sid = requireSessionIdFor(LDAP, "SessionContextManager.createNamingSignal");
		return new DirectoryRequestSignal(nextId(), sid, start, threadName());
	}

	public static SessionEvent createLog(Instant instant, String threadname, String lvl, String msg, String location) {
		var sid = requireSessionIdFor(EVENT, "SessionContextManager.createLog");
		return new SessionEvent(instant, lvl, msg, threadname, location, sid);
	}
	
	static UUID requireSessionIdFor(SessionEventMask mask, String action) {
		var ctx = currentContext();
		if(assertActiveContext(ctx, action)) {
			ctx.updateEventsMask(mask);
			return ctx.getSession().getId();
		}
		return null;
	}

	public static UUID nextId() {
		return randomUUID();
	}

	public static boolean isActiveContext(SessionContext ctx) {
		return nonNull(ctx) && (ctx.isStartup() || !ctx.isFullyCompleted());
	}
	
	static boolean assertActiveContext(SessionContext ctx, String action) {
		if(nonNull(ctx)) {
			if(ctx.isStartup() || !ctx.isFullyCompleted()) {
				return true;
			}
			REPORTER.warn("{}: session context is already completed", action);
		}
		else if(!threadName().startsWith(INSPECT_THREAD_PREFIX)) { //avoid report on inspect thread
			REPORTER.warn("{}: session context is null", action);
		}
		return false;
	}
	
	@FunctionalInterface
	public interface ContextPropagator extends AutoCloseable {
		
		@Override
		void close();
	}
}
