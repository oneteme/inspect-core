package org.usf.inspect;

import java.io.File;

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
public class SystemMonitoringProperties extends DefaultMonitoringProperties {

	private File disk = new File("/");

	void validate() { 
		if(enabled && !disk.exists()) {
			throw new IllegalArgumentException("disk=" + disk + " not found");
		}
	}
}
