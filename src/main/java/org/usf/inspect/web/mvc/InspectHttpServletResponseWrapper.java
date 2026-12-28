package org.usf.inspect.web.mvc;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.isNull;
import static java.util.Objects.nonNull;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import org.usf.inspect.web.StreamCaptor.StreamExchangeListener;

import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 
 * @author u$f 
 *
 */
public final class InspectHttpServletResponseWrapper extends HttpServletResponseWrapper {

	@Getter
	private final StreamExchangeListener listener;

	private ServletOutputStream outputStream;
	private PrintWriter writer;

    public InspectHttpServletResponseWrapper(HttpServletResponse response, StreamExchangeListener listener) {
        super(response);
        this.listener = listener;
    }

    @Override
    public ServletOutputStream getOutputStream() throws IOException {
        if(isNull(outputStream)) {
            this.outputStream = nonNull(listener) //cannot be null, but safety first 
            		? new InspectServletOutputStream(super.getOutputStream(), listener)
            		: super.getOutputStream();
        }
        return this.outputStream;
    }
    
    @Override
    public PrintWriter getWriter() throws IOException {
        if (isNull(writer)) {
        	var enc = getCharacterEncoding();
            var chr = nonNull(enc) ? Charset.forName(enc) : UTF_8;
            this.writer = new PrintWriter(new OutputStreamWriter(getOutputStream(), chr)); //autoFlush=false
        }
        return writer;
    }
    
    public long getWrittenBytes(){
    	return outputStream instanceof InspectServletOutputStream sos ? sos.size.get() : -1;
    }

    @RequiredArgsConstructor
    private static final class InspectServletOutputStream extends ServletOutputStream {
        
    	private final ServletOutputStream delegate;
    	private final StreamExchangeListener listener;
    	private final AtomicLong size = new AtomicLong(0);
    	private final AtomicBoolean closed = new AtomicBoolean();
    	
        @Override
        public void write(int b) throws IOException {
            delegate.write(b);
            sizeUp(1);
        }

        @Override
        public void write(byte[] b) throws IOException {
            write(b, 0, b.length); //see OutputStream.write(byte[] b)
        }
        
        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            delegate.write(b, off, len);
            sizeUp(len);
        }
        
        @Override
        public void write(ByteBuffer buffer) throws IOException {
            int len = buffer.remaining();
            try {
            	delegate.write(buffer);
            }
            finally {
            	sizeUp(len - buffer.remaining()); //in case delegate does not consume all bytes
			}
        }
        
        @Override
        public boolean isReady() {
            return delegate.isReady();
        }

        @Override
        public void setWriteListener(WriteListener writeListener) {
            delegate.setWriteListener(writeListener);
        }

        @Override
        public void flush() throws IOException {
            delegate.flush();
        }

        @Override
        public void close() throws IOException {
        	try {
        		delegate.close();
        	}
        	finally {
        		if(size.get() > 0 && closed.compareAndSet(false, true)) {
                	listener.onTransmissionEnd();
        		}
			}
        }
        
        private void sizeUp(int len) {
            if(len > 0 && size.getAndAdd(len) == 0) {
                 listener.onTransmissionStart();
            }
        }
    }
 }