package org.usf.inspect;

import static org.usf.inspect.Events.ALERT_ID;
import static org.usf.inspect.Events.ERROR_ID;
import static org.usf.inspect.Events.INFO_ID;
import static org.usf.inspect.Events.WARN_ID;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 
 * @author u$f
 *
 */
@Getter
@RequiredArgsConstructor
public enum LogLevel {
	
	INFO(INFO_ID), WARN(WARN_ID), ERROR(ERROR_ID), ALERT(ALERT_ID), 
	@Deprecated(forRemoval = true, since = "v1.2") REPORT(-1);

	private final int code;
}