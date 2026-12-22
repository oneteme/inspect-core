package org.usf.inspect.util;

import java.util.concurrent.Future;

import org.usf.inspect.core.ContextTask;

import lombok.RequiredArgsConstructor;
import lombok.experimental.Delegate;

/**
 * 
 * @author u$f
 *
 */
@RequiredArgsConstructor
public class ContextFuture<T> implements Future<T> {

	@Delegate
	final Future<T> delegate;
	final ContextTask contextTask;
	
	@Override
	public boolean cancel(boolean mayInterruptIfRunning) {
		var v = false;
		try {
			return v = delegate.cancel(mayInterruptIfRunning);
		}
		finally {
			if(v) {
				contextTask.onThreadCanceled();
			}
		}
	}
}
