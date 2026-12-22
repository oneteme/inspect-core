package org.usf.inspect.core;

import static org.usf.inspect.core.SessionContextManager.contextPropagator;

import java.util.function.Supplier;

/**
 * 
 * @author u$f
 *
 */
public final class ContextSupplier<T> extends ContextTask implements Supplier<T> {

	private final Supplier<T> delegate;
	
	public ContextSupplier(Supplier<T> delegate, SessionContext ctx, boolean threadCountUpdate) {
		super(ctx, threadCountUpdate);
		this.delegate = delegate;
		onThreadStart();
	}
	
	@Override
	public T get() {
	   	try(var sp = contextPropagator(sessionContext, "ContextPropagators.supplyInContext")){
	   		return delegate.get();
	   	}
	   	finally {
	   		onThreadEnd();
	   	}
	}
}
