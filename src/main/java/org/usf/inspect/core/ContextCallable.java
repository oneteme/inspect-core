package org.usf.inspect.core;

import static org.usf.inspect.core.SessionContextManager.contextPropagator;

import java.util.concurrent.Callable;

/**
 * 
 * @author u$f
 *
 */
public final class ContextCallable<T> extends ContextTask implements Callable<T> {

	private final Callable<T> delegate;
	
	public ContextCallable(Callable<T> delegate, SessionContext ctx, boolean threadCountUpdate) {
		super(ctx, threadCountUpdate);
		this.delegate = delegate;
		onThreadStart(); 
	}
	
	@Override
	public T call() throws Exception {
		try(var sp = contextPropagator(sessionContext, "ThreadCounterCallable.call")){
	   		return delegate.call();
	   	}
	   	finally {
	   		onThreadEnd();
	   	}
	}
}
