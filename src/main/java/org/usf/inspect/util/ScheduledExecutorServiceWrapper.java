package org.usf.inspect.util;

import static java.time.Clock.systemUTC;
import static java.util.Objects.nonNull;
import static java.util.Objects.requireNonNullElse;
import static org.usf.inspect.Helper.formatLocation;
import static org.usf.inspect.Helper.upperStackFrame;
import static org.usf.inspect.MainSessionType.SCHEDULE;
import static org.usf.inspect.core.BeanUtils.logWrappingBean;
import static org.usf.inspect.core.Constants.REPORTER;
import static org.usf.inspect.core.Constants.SCHEDULING_ENABLED;
import static org.usf.inspect.core.ExecutionTracer.mainSessionTracer;
import static org.usf.inspect.core.InspectConfiguration.getConfiguration;
import static org.usf.inspect.core.InspectExecutor.call;
import static org.usf.inspect.core.InspectExecutor.exec;
import static org.usf.inspect.core.SessionContextManager.currentContext;
import static org.usf.inspect.core.SessionContextManager.isActiveContext;

import java.lang.StackWalker.StackFrame;
import java.util.concurrent.Callable;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.usf.inspect.core.ContextCallable;
import org.usf.inspect.core.ContextRunnable;
import org.usf.inspect.core.ExecutionTracer;

/**
 * 
 * @author u$f
 *
 */
public class ScheduledExecutorServiceWrapper extends ExecutorServiceWrapper implements ScheduledExecutorService {

	private final boolean createSession; //create new main session for each scheduled task
	
	ScheduledExecutorServiceWrapper(ScheduledExecutorService es, boolean createSession) {
		super(es);
		this.createSession = createSession;
	}

	@Override
	public <V> ScheduledFuture<V> schedule(Callable<V> task, long delay, TimeUnit unit) {
		var ctx = currentContext();
		if(isActiveContext(ctx)) {
			var tcc = new ContextCallable<>(task, ctx, true);
			try { //wrap future for cancel
				return new ContextScheduledFuture<>(se().schedule(tcc, delay, unit), tcc);
			}
			catch (Throwable e) {
				onTaskRejected(tcc);
				throw e;
			}
		}
		return se().schedule(task, delay, unit);
	}

	@Override
	public ScheduledFuture<?> schedule(Runnable task, long delay, TimeUnit unit) {
		var ctx = currentContext();
		if(isActiveContext(ctx)) {
			var tcc = new ContextRunnable(task, ctx, true);
			try {
				return new ContextScheduledFuture<>(se().schedule(tcc, delay, unit), tcc);
			}
			catch (Throwable e) {
				onTaskRejected(tcc);
				throw e;
			}
		}
		return se().schedule(task, delay, unit);
	}

	@Override //do not propagate context for periodic tasks
	public ScheduledFuture<?> scheduleAtFixedRate(Runnable task, long initialDelay, long period, TimeUnit unit) {
		return se().scheduleAtFixedRate(createSession ? wrapAndTraceRunnable(task) : task, initialDelay, period, unit);
	}

	@Override //do not propagate context for periodic tasks
	public ScheduledFuture<?> scheduleWithFixedDelay(Runnable task, long initialDelay, long delay, TimeUnit unit) {
		return se().scheduleWithFixedDelay(createSession ? wrapAndTraceRunnable(task) : task, initialDelay, delay, unit);
	}
	
	ScheduledExecutorService se() {
		return (ScheduledExecutorService) es;
	}
	
	static Runnable wrapAndTraceRunnable(Runnable task) {
		var cnt = new AtomicLong();
		var frm = upperStackFrame(ScheduledExecutorServiceWrapper.class);
		return ()-> exec(task::run, scheduleSessionTracer(cnt, frm));
	}
	
	static <T> Callable<T> wrapAndTraceCallable(Callable<T> task){
		var cnt = new AtomicLong();
		var frm = upperStackFrame(ScheduledExecutorServiceWrapper.class);
		return ()-> call(task::call, scheduleSessionTracer(cnt, frm));
	}
	
	static <T> ExecutionTracer<T> scheduleSessionTracer(AtomicLong counter, StackFrame frame){
		return mainSessionTracer(systemUTC().instant(), SCHEDULE, sgn-> {
			if(nonNull(frame)) {
				sgn.setName(frame.getMethodName() + "#schedule_" + counter.incrementAndGet());
				sgn.setLocation(formatLocation(frame.getClassName(), frame.getMethodName()));
			}
		});
	}
	
	public static ScheduledExecutorService wrap(ScheduledExecutorService es) {
		return wrap(es, getConfiguration().isEnabled(SCHEDULING_ENABLED, false), null);
	}

	public static ScheduledExecutorService wrap(ScheduledExecutorService es, boolean createSession) {
		return wrap(es, createSession, null);
	}
	
	public static ScheduledExecutorService wrap(ScheduledExecutorService es, boolean createSession, String beanName) {
		if(nonNull(es) && getConfiguration().isEnabled()){
			if(es instanceof ScheduledExecutorServiceWrapper) {
				REPORTER.warn("ScheduledExecutorServiceWrapper.wrap: {} is already wrapped", es);
			}
			else {
				logWrappingBean(requireNonNullElse(beanName, "scheduledExecutorService"), es.getClass());
				if(es instanceof ThreadPoolExecutor tpe) {
					var handler = tpe.getRejectedExecutionHandler();
					tpe.setRejectedExecutionHandler(wrapRejectedExecutionHandler(handler, true));
				}
				return new ScheduledExecutorServiceWrapper(es, createSession);
			}
		}
		return es;
	}
}
