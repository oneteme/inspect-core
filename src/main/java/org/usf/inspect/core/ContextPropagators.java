package org.usf.inspect.core;

import static org.usf.inspect.core.SessionContextManager.currentContext;
import static org.usf.inspect.core.SessionContextManager.isActiveContext;

import java.util.concurrent.Callable;
import java.util.function.Supplier;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 
 * @author u$f
 *
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ContextPropagators {
	
    public static Runnable wrapRunnable(Runnable cmd) {
		return wrapRunnable(cmd, currentContext(), false);
    }
	
    public static Runnable wrapRunnable(Runnable cmd, boolean threadCountUpdate) {
		return wrapRunnable(cmd, currentContext(), threadCountUpdate);
    }
    
    public static Runnable wrapRunnable(Runnable cmd, SessionContext ctx, boolean threadCountUpdate) {
		return isActiveContext(ctx) ? new ContextRunnable(cmd, ctx, threadCountUpdate) : cmd;
    }
    
    public static <T> Callable<T> wrapCallable(Callable<T> cmd) {
		return wrapCallable(cmd, currentContext(), false);
	}

    public static <T> Callable<T> wrapCallable(Callable<T> cmd, boolean threadCountUpdate) {
		return wrapCallable(cmd, currentContext(), threadCountUpdate);
	}
	
    public static <T> Callable<T> wrapCallable(Callable<T> cmd, SessionContext ctx, boolean threadCountUpdate) {
		return isActiveContext(ctx) ? new ContextCallable<>(cmd, ctx, threadCountUpdate) : cmd;
	}
    
    public static <T> Supplier<T> wrapSupplier(Supplier<T> cmd) {
		return wrapSupplier(cmd, currentContext(), false);
    }
    
    public static <T> Supplier<T> wrapSupplier(Supplier<T> cmd, boolean threadCountUpdate) {
		return wrapSupplier(cmd, currentContext(), threadCountUpdate);
    }

    public static <T> Supplier<T> wrapSupplier(Supplier<T> cmd, SessionContext ctx, boolean threadCountUpdate) {//CompletableFuture.supplyAsync
		return isActiveContext(ctx) ? new ContextSupplier<>(cmd, ctx, threadCountUpdate) : cmd;
	}
}
