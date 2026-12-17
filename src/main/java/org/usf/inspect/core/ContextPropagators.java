package org.usf.inspect.core;

import static org.usf.inspect.core.SessionContextManager.contextPropagator;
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
	
    public static Runnable wrapRunnable(Runnable run) {
    	return wrapRunnable(run, true);
    }
	
    public static Runnable wrapRunnable(Runnable run, boolean updateThreadCount) {
    	var ctx = currentContext();
    	return isActiveContext(ctx) ? ()-> runInContext(run, ctx, updateThreadCount) : run;
	}
    
    public static void runInContext(Runnable run, SessionContext ctx, boolean updateThreadCount) {
       	try(var sp = contextPropagator(ctx, updateThreadCount, "ContextPropagators.runInContext")){
       		run.run();
       	}
    }
    
    public static <T> Callable<T> wrapCallable(Callable<T> cmd) {
		return wrapCallable(cmd, true);
	}

    public static <T> Callable<T> wrapCallable(Callable<T> cmd, boolean updateThreadCount) {
    	var ctx = currentContext();
    	return isActiveContext(ctx) ? ()-> callInContext(cmd, ctx, updateThreadCount) : cmd;
	}

    public static <T> T callInContext(Callable<T> cmd, SessionContext ctx, boolean updateThreadCount) throws Exception {
       	try(var sp = contextPropagator(ctx, updateThreadCount, "ContextPropagators.callInContext")){
       		return cmd.call();
       	}
    }
    
    public static <T> Supplier<T> wrapSupplier(Supplier<T> cmd) {//CompletableFuture.supplyAsync
    	return wrapSupplier(cmd, true);
    }
    
    public static <T> Supplier<T> wrapSupplier(Supplier<T> cmd, boolean updateThreadCount) {
    	var ctx = currentContext();
    	return isActiveContext(ctx) ? ()-> supplyInContext(cmd, ctx, updateThreadCount) : cmd;
	}
    
    public static <T> T supplyInContext(Supplier<T> cmd, SessionContext ctx, boolean updateThreadCount) {
       	try(var sp = contextPropagator(ctx, updateThreadCount, "ContextPropagators.supplyInContext")){
       		return cmd.get();
       	}
    }
}
