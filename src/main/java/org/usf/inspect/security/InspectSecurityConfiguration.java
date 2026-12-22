package org.usf.inspect.security;

import static java.time.Clock.systemUTC;
import static java.util.Collections.emptyList;
import static org.usf.inspect.Helper.formatLocation;
import static org.usf.inspect.LocalRequestType.EXEC;
import static org.usf.inspect.core.BeanUtils.logRegistringBean;
import static org.usf.inspect.core.Constants.SECURITY_ENABLED;
import static org.usf.inspect.core.ExecutionTracer.localRequestTracer;
import static org.usf.inspect.core.InspectExecutor.call;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.core.Authentication;
import org.usf.inspect.core.InspectCoreConfiguration;

import lombok.experimental.Delegate;

/**
 * 
 * @author u$f
 *
 */
@Configuration
@ConditionalOnBean(InspectCoreConfiguration.class) //inspect enabled
@ConditionalOnClass(name = "org.springframework.security.authentication.ProviderManager") //AuthenticationManager dependency present
@ConditionalOnProperty(name = SECURITY_ENABLED, havingValue = "true", matchIfMissing = true)
class InspectSecurityConfiguration {
	
	@Bean
	static BeanPostProcessor configureProviderManager() {
		return new BeanPostProcessor() {
			@Override
			public Object postProcessAfterInitialization(Object bean, String beanName) {
				return bean instanceof ProviderManager mng ? wrap(mng, beanName) : bean;
			}
		};
	}
	
	static ProviderManager wrap(ProviderManager mng, String beanName) {
		logRegistringBean(beanName, mng.getClass());
		return new TracedProviderManager(mng);
	}
	
	static final class TracedProviderManager extends ProviderManager { //@Delegate is not supported in anonymous class (javac)
		
		@Delegate
		private final ProviderManager delegate;
		
		TracedProviderManager(ProviderManager mng) {
			super(emptyList(), mng);
			this.delegate = mng;
		}
		
		@Override
		public Authentication authenticate(Authentication authentication) {
			return call(()-> delegate.authenticate(authentication), localRequestTracer(systemUTC().instant(), EXEC, req->{
//				req.setUser(authentication.getName()) risk of logging sensitive information
				req.setName("authenticate");
				req.setLocation(formatLocation(delegate.getClass().getName(), "authenticate"));
			}));
		}
	}
}