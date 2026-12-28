package org.usf.inspect.util;

import java.util.concurrent.ScheduledFuture;

import org.usf.inspect.core.ContextTask;

import lombok.experimental.Delegate;

/**
 * 
 * @author u$f
 *
 */
public final class ContextScheduledFuture<T> extends ContextFuture<T> implements ScheduledFuture<T> {

	@Delegate
	private final ScheduledFuture<T> scheduledDelegate;
	
	public ContextScheduledFuture(ScheduledFuture<T> scheduledDelegate, ContextTask contextTask) {
		super(scheduledDelegate, contextTask);
		this.scheduledDelegate = scheduledDelegate;
	}
	
	@Override //force to override cancel method to avoid delegate annotation
	public boolean cancel(boolean mayInterruptIfRunning) {
		return super.cancel(mayInterruptIfRunning);
	}
}
