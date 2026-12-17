package org.usf.inspect.util;

import static java.util.Arrays.stream;
import static java.util.Objects.nonNull;
import static java.util.stream.StreamSupport.stream;
import static org.usf.inspect.core.Constants.STREAM_ENABLED;
import static org.usf.inspect.core.InspectConfiguration.getConfiguration;
import static org.usf.inspect.core.SessionContextManager.contextPropagator;
import static org.usf.inspect.core.SessionContextManager.currentContext;
import static org.usf.inspect.core.SessionContextManager.isActiveContext;

import java.util.Collection;
import java.util.Spliterator;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.usf.inspect.core.SessionContext;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Delegate;

/**
 * 
 * @author u$f
 *
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class StreamProxy {

	@SafeVarargs
	public static <T> Stream<T> parallelStream(T... array) {
		return parallel(stream(array));
	}

	public static <T> Stream<T> parallelStream(Collection<T> c) {
		return parallel(c.stream());
	}

	public static <T> Stream<T> parallel(Stream<T> stream) {
		return trackStream(stream.parallel());
	}
	
	public static <T> Stream<T> trackStream(Stream<T> stream) {
		if(nonNull(stream) && getConfiguration().isEnabled(STREAM_ENABLED, true)){
			var ctx = currentContext();
			if(isActiveContext(ctx)) {
				var cs = new ContextSpliterator<>(stream.spliterator(), ctx);
				return stream(cs, stream.isParallel()).onClose(stream::close);
			}
		}
		return stream;
	}
	
	@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
	static final class ContextSpliterator<T> implements Spliterator<T> {
		
		@Delegate
	    private final Spliterator<T> delegate;
	    private final SessionContext ctx;

	    @Override 
	    public boolean tryAdvance(Consumer<? super T> action) {
	    	try(var sp = contextPropagator(ctx, true, "ContextSpliterator.tryAdvance")){
	    		return delegate.tryAdvance(action);
	    	}
	    }
	    
	    @Override 
	    public void forEachRemaining(Consumer<? super T> action) {
	    	try(var sp = contextPropagator(ctx, true, "ContextSpliterator.forEachRemaining")){
	    		delegate.forEachRemaining(action);
	    	}
	    }
	    
	    @Override 
	    public Spliterator<T> trySplit() {
	        var s = delegate.trySplit();
	        return nonNull(s) ? new ContextSpliterator<>(s, ctx) : null;
	    }
	}
}
