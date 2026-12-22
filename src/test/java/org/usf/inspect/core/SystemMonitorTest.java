package org.usf.inspect.core;

import static java.lang.Runtime.getRuntime;
import static java.lang.management.ManagementFactory.getMemoryMXBean;
import static java.lang.management.ManagementFactory.getOperatingSystemMXBean;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.usf.inspect.core.SystemMonitor.processCpuLoadSupplier;
import static org.usf.inspect.core.SystemMonitor.toMb;
import static org.usf.inspect.core.TestTraceHub.getTraces;

import java.io.File;
import java.lang.management.OperatingSystemMXBean;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.usf.inspect.InstanceEnvironment;
import org.usf.inspect.SystemMetrics;
import org.usf.inspect.SystemMonitoringProperties;

/**
 * 
 * @author u$f
 *
 */
@ExtendWith(TestTraceHub.class)
class SystemMonitorTest {

	private static final long MB = 1024L * 1024;

	@TempDir
	File disk;

	@ParameterizedTest
	@CsvSource({
		"0, 0",
		"1, 0",
		"1048575, 0",
		"1048576, 1",
		"1048577, 1",
		"5242880, 5",
		"1073741824, 1024",
		"-1, -1",
		"-1048576, -1"})
	void should_convert_bytes_to_megabytes(long bytes, int expected) {
		assertEquals(expected, toMb(bytes));
	}

	@Test
	void should_set_machine_resource_on_instance_emit() {
		var instance = newInstanceEnvironment();
		assertNull(instance.getResource());

		new SystemMonitor(disk, 2048 * MB, ()-> 0).onInstanceEmit(instance);

		var heap = getMemoryMXBean().getHeapMemoryUsage();
		var res = instance.getResource();
		assertNotNull(res);
		assertEquals(toMb(heap.getInit()), res.getMinHeap());
		assertEquals(toMb(heap.getMax()), res.getMaxHeap());
		assertEquals(2048, res.getDiskTotalSpace());
		assertEquals(getRuntime().availableProcessors(), res.getAvailableProcessors());
	}

	@Test
	void should_not_emit_trace_on_instance_emit() {
		new SystemMonitor(disk, disk.getTotalSpace(), ()-> 0).onInstanceEmit(newInstanceEnvironment());

		assertTrue(getTraces().isEmpty());
	}

	@Test
	void should_emit_system_metrics_on_schedule() {
		var total = disk.getTotalSpace();

		new SystemMonitor(disk, total, ()-> 1234).onSchedule();

		assertEquals(1, getTraces().size());
		var metrics = assertInstanceOf(SystemMetrics.class, getTraces().get(0));
		assertNotNull(metrics.getInstant());
		assertTrue(metrics.getUsedHeap() >= 0);
		assertTrue(metrics.getUsedHeap() <= metrics.getCommitedHeap());
		assertTrue(metrics.getUsedDiskSpace() >= 0);
		assertTrue(metrics.getUsedDiskSpace() <= toMb(total));
		assertTrue(metrics.getActiveThreadCount() > 0);
		assertTrue(metrics.getDaemonThreadCount() >= 0);
		assertEquals(1234, metrics.getCpuUsage());
		assertNull(metrics.getInstanceId());
	}

	@Test
	void should_emit_unknown_used_disk_space_when_disk_not_found() {
		var missing = new File(disk, "missing");

		new SystemMonitor(missing, missing.getTotalSpace(), ()-> 0).onSchedule();

		var metrics = assertInstanceOf(SystemMetrics.class, getTraces().get(0));
		assertEquals(-1, metrics.getUsedDiskSpace());
	}

	@Test
	void should_emit_unknown_cpu_usage_when_cpu_load_unavailable() {
		new SystemMonitor(disk, disk.getTotalSpace(), ()-> -1).onSchedule();

		var metrics = assertInstanceOf(SystemMetrics.class, getTraces().get(0));
		assertEquals(-1, metrics.getCpuUsage());
	}

	@Test
	void should_emit_full_cpu_usage_when_cpu_load_is_maximal() {
		new SystemMonitor(disk, disk.getTotalSpace(), ()-> 10000).onSchedule();

		var metrics = assertInstanceOf(SystemMetrics.class, getTraces().get(0));
		assertEquals(10000, metrics.getCpuUsage());
	}

	@Test
	void should_emit_one_system_metrics_per_schedule() {
		var monitor = new SystemMonitor(disk, disk.getTotalSpace(), ()-> 0);

		monitor.onSchedule();
		monitor.onSchedule();
		monitor.onSchedule();

		assertEquals(3, getTraces().size());
		getTraces().forEach(t-> assertInstanceOf(SystemMetrics.class, t));
	}

	@Test
	void should_monitor_configured_disk_when_created_from_properties() {
		var prop = new SystemMonitoringProperties();
		prop.setDisk(disk);
		var monitor = new SystemMonitor(prop);
		var instance = newInstanceEnvironment();

		monitor.onInstanceEmit(instance);
		monitor.onSchedule();

		assertEquals(toMb(disk.getTotalSpace()), instance.getResource().getDiskTotalSpace());
		var metrics = assertInstanceOf(SystemMetrics.class, getTraces().get(0));
		assertTrue(metrics.getUsedDiskSpace() >= 0);
		assertTrue(metrics.getCpuUsage() >= -1 && metrics.getCpuUsage() <= 10000);
	}

	@Test
	void should_supply_cpu_load_within_range_for_platform_bean() {
		var load = processCpuLoadSupplier(getOperatingSystemMXBean()).getAsInt();

		assertTrue(load >= -1 && load <= 10000, "unexpected cpu load: " + load);
	}

	@Test
	void should_supply_unknown_cpu_load_when_bean_is_not_supported() {
		var supplier = processCpuLoadSupplier(mock(OperatingSystemMXBean.class));

		assertEquals(-1, supplier.getAsInt());
	}

	@ParameterizedTest
	@CsvSource({
		"0.0, 0",
		"0.00004, 0",
		"0.00005, 1",
		"0.123456, 1235",
		"0.5, 5000",
		"1.0, 10000"})
	void should_supply_cpu_load_as_hundredths_of_percent(double load, int expected) {
		var bean = mock(com.sun.management.OperatingSystemMXBean.class);
		when(bean.getProcessCpuLoad()).thenReturn(load);

		assertEquals(expected, processCpuLoadSupplier(bean).getAsInt());
	}

	@Test
	void should_supply_unknown_cpu_load_when_bean_returns_negative_value() {
		var bean = mock(com.sun.management.OperatingSystemMXBean.class);
		when(bean.getProcessCpuLoad()).thenReturn(-1.0);

		assertEquals(-1, processCpuLoadSupplier(bean).getAsInt());
	}

	@Test
	void should_supply_unknown_cpu_load_when_bean_returns_nan() {
		var bean = mock(com.sun.management.OperatingSystemMXBean.class);
		when(bean.getProcessCpuLoad()).thenReturn(Double.NaN);

		assertEquals(-1, processCpuLoadSupplier(bean).getAsInt());
	}

	@Test
	void should_supply_unknown_cpu_load_when_bean_throws_exception() {
		var bean = mock(com.sun.management.OperatingSystemMXBean.class);
		when(bean.getProcessCpuLoad()).thenThrow(new IllegalStateException("unavailable"));

		assertEquals(-1, processCpuLoadSupplier(bean).getAsInt());
	}

	@Test
	void should_supply_latest_cpu_load_on_each_call() {
		var bean = mock(com.sun.management.OperatingSystemMXBean.class);
		when(bean.getProcessCpuLoad()).thenReturn(0.25, 0.75);
		var supplier = processCpuLoadSupplier(bean);

		assertEquals(2500, supplier.getAsInt());
		assertEquals(7500, supplier.getAsInt());
	}

	private static InstanceEnvironment newInstanceEnvironment() {
		return new InstanceEnvironment(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
	}
}
