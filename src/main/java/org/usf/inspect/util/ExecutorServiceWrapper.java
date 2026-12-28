package org.usf.inspect.util;

import static java.util.Objects.nonNull;
import static java.util.Objects.requireNonNullElse;
import static org.usf.inspect.core.BeanUtils.logWrappingBean;
import static org.usf.inspect.core.Constants.REPORTER;
import static org.usf.inspect.core.InspectConfiguration.getConfiguration;
import static org.usf.inspect.core.SessionContextManager.currentContext;
import static org.usf.inspect.core.SessionContextManager.isActiveContext;

import java.util.Collection;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.usf.inspect.core.SessionContext;
import org.usf.inspect.core.ContextTask;
import org.usf.inspect.core.ContextCallable;
import org.usf.inspect.core.ContextRunnable;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Delegate;

/**
 * 
 * @author u$f
 *
 */
@RequiredArgsConstructor(access = AccessLevel.PROTECTED)
public class ExecutorServiceWrapper implements ExecutorService {
	
	@Delegate
	final ExecutorService es;
	
	@Override
	public <T> Future<T> submit(Callable<T> task) {
		var ctx = currentContext();
		if(isActiveContext(ctx)) {
			var tcc = new ContextCallable<>(task, ctx, true);
			try {
				return new ContextFuture<>(es.submit(tcc), tcc);
			}
			catch (Throwable e) {
				onTaskRejected(tcc);
				throw e;
			}
		}
		return es.submit(task);
	}
	
	@Override
	public Future<?> submit(Runnable task) {
		var ctx = currentContext();
		if(isActiveContext(ctx)) {
			var tcc = new ContextRunnable(task, ctx, true);
			try {
				return new ContextFuture<>(es.submit(tcc), tcc);
			}
			catch (Throwable e) {
				onTaskRejected(tcc);
				throw e;
			}
		}
		return es.submit(task);
	}
	
	@Override
	public <T> Future<T> submit(Runnable task, T result) {
		var ctx = currentContext();
		if(isActiveContext(ctx)) {
			var tcc = new ContextRunnable(task, ctx, true);
			try {
				return new ContextFuture<>(es.submit(tcc, result), tcc);
			}
			catch (Throwable e) {
				onTaskRejected(tcc);
				throw e;
			}
		}
		return es.submit(task, result);
	}
	
	@Override
	public void execute(Runnable task) {
		var ctx = currentContext();
		if(isActiveContext(ctx)) {
			var tcc = new ContextRunnable(task, ctx, true);
			try {
				es.execute(tcc);
			}
			catch (Throwable e) {
				onTaskRejected(tcc);
				throw e;
			}
		}
		else {
			es.execute(task);
		}
	}
	
	@Override
	public <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> tasks) throws InterruptedException {
		var ctx = currentContext();
		if(isActiveContext(ctx)) {
			tasks = wrapCallables(tasks, ctx);
			try {
				return es.invokeAll(tasks);
			}
			catch (Throwable e) {
				onTaskRejected(tasks); //release context for all tasks
				throw e;
			}
		}
		return es.invokeAll(tasks);
	}
	

	@Override
	public <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> tasks, long timeout, TimeUnit unit) throws InterruptedException {
		var ctx = currentContext();
		if(isActiveContext(ctx)) {
			tasks = wrapCallables(tasks, ctx);
			try {
				return es.invokeAll(tasks, timeout, unit);
			}
			catch (Throwable e) {
				onTaskRejected(tasks); //release context for all tasks
				throw e;
			}
		}
		return es.invokeAll(tasks, timeout, unit);
	}

	@Override
	public <T> T invokeAny(Collection<? extends Callable<T>> tasks) throws InterruptedException, ExecutionException {
		var ctx = currentContext();
		if(isActiveContext(ctx)) {
			tasks = wrapCallables(tasks, ctx);
			try {
				return es.invokeAny(tasks);
			}
			finally {
				onTaskRejected(tasks); //release context for all tasks
			}
		}
		return es.invokeAny(tasks);
	}
	
	@Override
	public <T> T invokeAny(Collection<? extends Callable<T>> tasks, long timeout, TimeUnit unit)
			throws InterruptedException, ExecutionException, TimeoutException {
		var ctx = currentContext();
		if(isActiveContext(ctx)) {
			tasks = wrapCallables(tasks, ctx);
			try {
				return es.invokeAny(tasks, timeout, unit);
			}
			finally {
				onTaskRejected(tasks); //release context for all tasks
			}
		}
		return es.invokeAny(tasks, timeout, unit);
	}
	
	static <T> Collection<? extends Callable<T>> wrapCallables(Collection<? extends Callable<T>> tasks, SessionContext ctx) {
		return tasks.stream().map(t-> new ContextCallable<>(t, ctx, true)).toList();
	}
	
	public static ExecutorService wrap(ExecutorService es) {
		return wrap(es, null);
	}
	
	public static ExecutorService wrap(ExecutorService es, String beanName) {
		if(nonNull(es) && getConfiguration().isEnabled()){ //context propagation only 
			if(es instanceof ExecutorServiceWrapper) {
				REPORTER.warn("ExecutorServiceWrapper.wrap: {} is already wrapped", es);
			}
			else {
				logWrappingBean(requireNonNullElse(beanName, "executorService"), es.getClass());
				if(es instanceof ThreadPoolExecutor tpe) {
					var handler = tpe.getRejectedExecutionHandler();
					tpe.setRejectedExecutionHandler(wrapRejectedExecutionHandler(handler, true));
				}
				return new ExecutorServiceWrapper(es);
			}
		}
		return es;
	}
	
	public static RejectedExecutionHandler wrapRejectedExecutionHandler(RejectedExecutionHandler handler, boolean silentDiscardOnly) {
	    return (r, e) -> {
	        if (handler instanceof ThreadPoolExecutor.DiscardOldestPolicy) {
	            var oldest = e.getQueue().peek(); // get the oldest task in the queue, it will be discarded by the DiscardOldestPolicy
	            handler.rejectedExecution(r, e);
	            if (nonNull(oldest) && !e.isShutdown()) {
	                onTaskRejected(oldest);
	            }
	        }
	        else {
        		try {
                    handler.rejectedExecution(r, e);
                } catch (Exception ex) {
                	if(!silentDiscardOnly) {
                		onTaskRejected(r);
                	} // else catched in ExecutorServiceWrapper
                    throw ex;
                }
	        	if (handler instanceof ThreadPoolExecutor.DiscardPolicy) { //silently discards the rejected task
	        		onTaskRejected(r);
	        	}
	        }
	    };
	}
	
	static <T> void onTaskRejected(Collection<? extends Callable<T>> tasks) {
		for(var call : tasks) {
			onTaskRejected(call);
		}
	}
	
	static void onTaskRejected(Callable<?> task) {
		if(task instanceof ContextTask ct) {
			ct.onThreadCanceled();
		}
	}
	
	static void onTaskRejected(Runnable task) {
		if(task instanceof ContextTask ct) {
			ct.onThreadCanceled();
		}
	}
}
