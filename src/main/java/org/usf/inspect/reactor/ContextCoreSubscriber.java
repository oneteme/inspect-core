package org.usf.inspect.reactor;

import static java.util.Objects.isNull;
import static java.util.Objects.nonNull;
import static org.usf.inspect.core.Constants.REPORTER;
import static org.usf.inspect.core.SessionContextManager.contextPropagator;
import static org.usf.inspect.core.SessionContextManager.isActiveContext;

import org.reactivestreams.Subscription;
import org.usf.inspect.core.SessionContext;
import org.usf.inspect.core.SessionContextManager;
import org.usf.inspect.core.ContextTask;

import reactor.core.CoreSubscriber;
import reactor.core.Scannable;
import reactor.util.context.Context;

/**
 * Restores the inspect session around every Reactor signal.
 * <p>
 * The first proxy of a chain (root, resolved from the current thread) publishes the session into the Reactor
 * {@link Context} and owns the session thread counter (released once on terminal signal or {@code cancel}).
 * Upstream proxies (resolved from the {@link Context}) only restore the {@code ThreadLocal}: no counting,
 * no subscription wrapping, so operator fusion is preserved.
 *
 * @author u$f
 */
public final class ContextCoreSubscriber<T> extends ContextTask implements CoreSubscriber<T>, Subscription {

	static final String SESSION_CONTEXT_KEY = "inspect.context";
	
	private final CoreSubscriber<? super T> sub;
	private Subscription subscription; //root only
	private volatile Context context; //root only, lazy

	private ContextCoreSubscriber(CoreSubscriber<? super T> sub, SessionContext ctx, boolean threadCountUpdate) {
		super(ctx, threadCountUpdate);
		this.sub = sub;
	}

	public static <T> CoreSubscriber<? super T> lift(Scannable scn, CoreSubscriber<? super T> sub) {
		if(sub instanceof ContextCoreSubscriber<?>) {
	        return sub;
	    }
		var ctx = sub.currentContext().<SessionContext>getOrDefault(SESSION_CONTEXT_KEY, null);
		if(nonNull(ctx)) {
			return new ContextCoreSubscriber<>(sub, ctx, false); //upstream of a root
		}
		ctx = SessionContextManager.currentContext();
		return isActiveContext(ctx) ? new ContextCoreSubscriber<>(sub, ctx, true) : sub;
	}

	@Override
	public void onSubscribe(Subscription s) {
		if(canUpdateThreadCount()) { //root only
			this.subscription = s;
			try(var sp = contextPropagator(sessionContext, "CoreSubscriberProxy.onSubscribe")) {
				onThreadStart(); //before any synchronous signal
				sub.onSubscribe(this);
			}
		}
		else {
			try(var sp = contextPropagator(sessionContext, "CoreSubscriberProxy.onSubscribe")) {
				sub.onSubscribe(s); //pass-through, keeps fusion
			}
		}
	}

	@Override
	public void onNext(T t) {
		try(var sp = contextPropagator(sessionContext, "CoreSubscriberProxy.onNext")) {
			sub.onNext(t);
		}
	}

	@Override
	public void onError(Throwable t) {
		try(var sp = contextPropagator(sessionContext, "CoreSubscriberProxy.onError")) {
			sub.onError(t);
		}
		finally {
			onThreadCanceled();
		}
	}

	@Override
	public void onComplete() {
		try(var sp = contextPropagator(sessionContext, "CoreSubscriberProxy.onComplete")) {
			sub.onComplete();
		}
		finally {
			onThreadEnd();
		}
	}

	@Override
	public Context currentContext() {
		if(canUpdateThreadCount()) { //root only
			var c = context;
			if(isNull(c)) {
				synchronized (this) {
					context = c = sub.currentContext().put(SESSION_CONTEXT_KEY, sessionContext);
				}
			}
			return c;
		}
		return sub.currentContext(); //already contains the session
	}

	@Override
	public void request(long n) {
		if(nonNull(subscription)) {
			subscription.request(n);
		}
		else {
			REPORTER.warn("CoreSubscriberProxy.request: subscription cannot be null");
		}
	}

	@Override
	public void cancel() {
		if(nonNull(subscription)) {
			try {
				subscription.cancel();
			}
			finally {
				onThreadCanceled();
			}
		}
		else {
			REPORTER.warn("CoreSubscriberProxy.cancel: subscription cannot be null");
		}
	}
}