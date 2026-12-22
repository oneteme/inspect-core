package org.usf.inspect.core;

import static java.util.Objects.nonNull;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 
 * @author u$f
 *
 */
public class ContextTask {
	
	protected final SessionContext sessionContext;
	protected final AtomicBoolean threadCountUpdate;
	
	public ContextTask(SessionContext context, boolean threadCountUpdate) {
		this.sessionContext = context;
		this.threadCountUpdate = threadCountUpdate ? new AtomicBoolean() : null;
	}
	
	public boolean canUpdateThreadCount() {
		return nonNull(threadCountUpdate);
	}
	
	public void onThreadStart() {
		if(canUpdateThreadCount() && threadCountUpdate.compareAndSet(false, true)) {
			sessionContext.threadCountUp();
		}
	}
	
	public void onThreadCanceled() {
		onThreadEnd();
	}

	public void onThreadEnd() {
		if(canUpdateThreadCount() && threadCountUpdate.compareAndSet(true, false)) {
			sessionContext.threadCountDown();
		}
	}	
}
