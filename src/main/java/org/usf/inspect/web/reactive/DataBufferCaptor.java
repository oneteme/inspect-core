package org.usf.inspect.web.reactive;

import static java.lang.Math.min;
import static java.util.Objects.isNull;
import static java.util.Objects.nonNull;
import static org.usf.inspect.core.Constants.REPORTER;

import java.io.ByteArrayOutputStream;
import java.util.concurrent.CancellationException;

import org.springframework.core.io.buffer.DataBuffer;
import org.usf.inspect.web.StreamCaptor;

import lombok.RequiredArgsConstructor;
import reactor.core.publisher.Flux;

/**
 * 
 * @author u$f
 *
 */
@RequiredArgsConstructor
final class DataBufferCaptor implements StreamCaptor {

	private static final int MAX_BYTES_TO_CAPTURE = 4096; //4ko

	private final StreamExchangeListener listener;

	private ByteArrayOutputStream bufferStream;
	private byte[] bytes;
	private long size;
	private Throwable throwable;

	private volatile boolean complete = false;

	Flux<DataBuffer> handle(Flux<DataBuffer> flux, boolean readContent) {
		if(readContent) {
			bufferStream = new ByteArrayOutputStream(MAX_BYTES_TO_CAPTURE);
		}
		return flux.doOnSubscribe(s-> start())
		.doOnNext(this::onBuffer)
		.doOnError(this::end)
		.doOnCancel(()-> end(new CancellationException("cancelled")))
		.doOnComplete(()-> end(null));
	}
	
	void onBuffer(DataBuffer db) {
		var readable = db.readableByteCount();
		size += readable; //can be called multiple times if the buffer is split into several chunks
		if(nonNull(bufferStream) && readable > 0) {
			var remaining = MAX_BYTES_TO_CAPTURE - bufferStream.size();
			if(remaining > 0) {
				try(var it=db.readableByteBuffers()) {
					int remainingToRead = min(readable, remaining);
					while(it.hasNext() && remainingToRead>0) {
						var slice = it.next().duplicate(); //duplicate to avoid changing the position of the original buffer
						int count = min(slice.remaining(), remainingToRead);
						if (count > 0) {
							var chunk = new byte[count];
							slice.get(chunk);
							bufferStream.write(chunk, 0, count);
							remainingToRead -= count;
						}
						else {
							break;
						}
					}
				} catch (Exception e) {
					REPORTER.error("DataBufferCaptor.onBuffer: failed to capture buffer", e);
					this.bufferStream = null; // stop capturing, keep counting
				}
			}
		}
	}
	
	void start() {
		if(!complete) {
			try {
				listener.onTransmissionStart();
			}
			catch (Exception e) {
				REPORTER.error("DataBufferCaptor.start: failed to capture buffer", e);
			}
		}
	}
	
	void end(Throwable t) {
		if(!complete) {
			complete = true;
			try {
				throwable = t;
				if(nonNull(bufferStream) && isNull(bytes)) {
					bytes = bufferStream.toByteArray();
				}
				listener.onTransmissionEnd();
			}
			catch (Exception e) {
				REPORTER.error("DataBufferCaptor.end: failed to capture buffer", e);
			}
		}
	}

	@Override
	public byte[] transferedBytes() {
		return bytes;
	}

	@Override
	public long transferedSize() {
		return size;
	}
	
	@Override
	public Throwable throwable() {
		return throwable;
	}
}