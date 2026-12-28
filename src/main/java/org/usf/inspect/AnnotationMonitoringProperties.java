package org.usf.inspect;

import static java.util.Collections.emptySet;

import java.util.Set;

import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 
 * @author u$f
 *
 */
@Getter
@Setter
@ToString
public class AnnotationMonitoringProperties extends DefaultMonitoringProperties {
	
	public static final String SPRING_CAHCE = "sprting.cache"; // exclude all cache annotation
	public static final String SPRING_SCHEDULE = "sprting.schedule"; //exclude  Scheduled &  Schedules annotation
	public static final String SPRING_TRANSACTION = "sprting.transaction"; //exclude Transactional annotation
	public static final String INSPECT_TRACEABLE = "inspect.traceable"; //exclude TraceableStage annotation

	private Set<String> excludes = emptySet();
}
