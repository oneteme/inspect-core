package org.usf.inspect.core;

import static org.usf.inspect.core.SessionContextManager.contextPropagator;

/**
 * 
 * @author u$f
 *
 */
public final class ContextRunnable extends ContextTask implements Runnable {
	
	private final Runnable delegate;
	
	public ContextRunnable(Runnable delegate, SessionContext ctx, boolean threadCountUpdate) {
		super(ctx, threadCountUpdate);
		this.delegate = delegate;
		onThreadStart();
	}

	@Override
	public void run() {
		try(var sp = contextPropagator(sessionContext, "ContextPropagators.runInContext")){
			delegate.run();
	   	}
	   	finally {
	   		onThreadEnd();
	   	}
	}
}