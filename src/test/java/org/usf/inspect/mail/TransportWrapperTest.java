package org.usf.inspect.mail;

import static jakarta.mail.Message.RecipientType.TO;
import static java.lang.System.getProperty;
import static java.time.Instant.now;
import static java.util.Collections.emptyMap;
import static java.util.Objects.nonNull;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.usf.inspect.MailAction.CONNECTION;
import static org.usf.inspect.MailAction.DISCONNECTION;
import static org.usf.inspect.MailAction.EXECUTE;
import static org.usf.inspect.MailCommand.SEND;
import static org.usf.inspect.core.DualEventTracer.APP_UNAUTHORIZED;
import static org.usf.inspect.core.DualEventTracer.CNX_ERROR;
import static org.usf.inspect.core.DualEventTracer.CNX_REFUSED;
import static org.usf.inspect.core.DualEventTracer.CNX_SSL_ERROR;
import static org.usf.inspect.core.DualEventTracer.CNX_TIMEOUT;
import static org.usf.inspect.core.DualEventTracer.CNX_UNKNOWN_HOST;
import static org.usf.inspect.core.DualEventTracer.INT_ERROR;
import static org.usf.inspect.core.DualEventTracer.INT_TIMEOUT;
import static org.usf.inspect.core.DualEventTracer.SUCCESS;
import static org.usf.inspect.core.TestTraceHub.getTraces;
import static org.usf.inspect.core.TraceAssertions.assertChronologicalTraces;
import static org.usf.inspect.core.TraceAssertions.assertExceptionTrace;
import static org.usf.inspect.core.TraceAssertions.assertRequestSignal;
import static org.usf.inspect.core.TraceAssertions.assertRequestStage;
import static org.usf.inspect.core.TraceAssertions.assertRequestUpdate;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.usf.inspect.EventTrace;
import org.usf.inspect.MailRequestSignal;
import org.usf.inspect.MailRequestStage;
import org.usf.inspect.MailRequestUpdate;
import org.usf.inspect.MapSource;
import org.usf.inspect.core.TestTraceHub;

import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.ServerSetup;

import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.NoSuchProviderException;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

/**
 * 
 * @author u$f
 *
 */
@ExtendWith(TestTraceHub.class)
class TransportWrapperTest {

	private static String HOST = "localhost";  // greenMail.getSmtp().getBindTo() return 127.0.0.1
	private static String PORT = "3025";
	
	private static GreenMail greenMail = getGreenMail();
	private static String USER = getProperty("user.name");
	
	static GreenMail getGreenMail() {
		var setup = new ServerSetup(Integer.parseInt(PORT), HOST, ServerSetup.PROTOCOL_SMTP);
		return new GreenMail(setup);
	}

	@BeforeEach
	void setUp() {
		greenMail.start();
	}

	@AfterEach
	void tearDown() {
		greenMail.stop();
	}
	
	@Test
	void test_interface_timeout() throws NoSuchProviderException, IOException{
		try (var srv = new ServerSocket(0)) {
		    test_connection_failure(INT_TIMEOUT, Map.of(
		    		"mail.smtp.port", srv.getLocalPort(), 
		    		"mail.smtp.timeout", 50));
		}
	}
	
	@ParameterizedTest
	@MapSource({
		"mail.smtp.host=myhost,status=" + CNX_UNKNOWN_HOST,
		"mail.smtp.port=125,status=" + CNX_REFUSED,
		"mail.smtp.connectiontimeout=5,mail.smtp.host=192.0.2.1,status=" + CNX_TIMEOUT,
		"mail.smtp.starttls.required=true,status=" + INT_ERROR,
		"mail.smtp.ssl.enable=true,status=" + CNX_SSL_ERROR,
		"mail.smtp.auth=true,status=" + APP_UNAUTHORIZED,
	})
	void test_connection_failure(int status, Map<String, Object> map) throws NoSuchProviderException {
        var prp = initSmtpProperties(map);
        var ses = Session.getInstance(prp);
		var wrp = new TransportWrapper(ses.getTransport(), new MailConnectionLifecycleTracer());

		var before = now();
	    assertThrows(MessagingException.class, wrp::connect); 
		var after = now();
		
		assertConnectionFailedTraces(status, prp, getTraces());
		assertChronologicalTraces(before, after, getTraces());
	}
	
	static void assertConnectionFailedTraces(int status, Properties props, List<EventTrace> traces) {
		assertEquals(4, traces.size());
		int idx=0;

		var sgn = assertRequestSignal("smtp", props.getProperty("mail.smtp.host"), -1, USER, MailRequestSignal.class, traces.get(idx++));
		assertRequestStage(CONNECTION.name(), null, idx, null, sgn.getId(), MailRequestStage.class, traces.get(idx++));
		assertExceptionTrace(idx-1, sgn.getId(), traces.get(idx++));
		assertRequestUpdate(status, null, sgn.getId(), MailRequestUpdate.class, traces.get(idx));
	}
	
	@Test
	void test_connection_lost() throws MessagingException {
        var prp = initSmtpProperties(emptyMap());
        var ses = Session.getInstance(prp);
		var wrp = new TransportWrapper(ses.getTransport(), new MailConnectionLifecycleTracer());

		var before = now();
		wrp.connect();
		try {
			greenMail.stop();
			var msg = buildMessage(ses);
			var rcp = msg.getAllRecipients();
			assertThrows(MessagingException.class, ()-> wrp.sendMessage(msg, rcp));
		}
		finally {
			wrp.close();
		}
		var after = now();
		
		assertConnectionLostTraces(CNX_ERROR, prp, getTraces());
		assertChronologicalTraces(before, after, getTraces());
	}
	
	static void assertConnectionLostTraces(int status, Properties props, List<EventTrace> traces) {
		assertEquals(6, traces.size());
		var idx=0;

		var sgn = assertRequestSignal("smtp", props.getProperty("mail.smtp.host"), -1, USER, MailRequestSignal.class, traces.get(idx++));
		assertRequestStage(CONNECTION.name(), null, idx, null, sgn.getId(), MailRequestStage.class, traces.get(idx++));
		assertRequestStage(EXECUTE.name(), SEND.name(), idx, null, sgn.getId(), MailRequestStage.class, traces.get(idx++));
		assertExceptionTrace(idx-1, sgn.getId(), traces.get(idx++));
		assertRequestStage(DISCONNECTION.name(), null, idx-1, null, sgn.getId(), MailRequestStage.class, traces.get(idx++));
		assertRequestUpdate(status, "EMIT", sgn.getId(), MailRequestUpdate.class, traces.get(idx));
	}

	@ParameterizedTest
	@ValueSource(ints = {0,1,10})
	void test_send_message(int nMail) throws MessagingException {
		var props = initSmtpProperties(emptyMap());
        var ses = Session.getInstance(props);
        var arr = new Message[nMail];
        for(var i=0; i<arr.length; i++) {
        	arr[i] = buildMessage(ses);
        }
		var before = now();
		assertDoesNotThrow(()-> sendMessages(ses, arr));
		var after = now();

		assertRequestTraces(nMail, props, getTraces());
		assertChronologicalTraces(before, after, getTraces());
	}
	
	static void assertRequestTraces(int nMail, Properties props, List<EventTrace> traces){
		assertEquals(4+nMail, traces.size());
		var idx = 0;
		
		var signal = assertRequestSignal("smtp", props.getProperty("mail.smtp.host"), -1, USER, MailRequestSignal.class, traces.get(idx++));
		assertRequestStage(CONNECTION.name(), null, idx, null, signal.getId(), MailRequestStage.class, traces.get(idx++));
		for(int i=0; i<nMail; i++) {
			assertRequestStage(EXECUTE.name(), SEND.name(), idx, null, signal.getId(), MailRequestStage.class, traces.get(idx++));
		}
		assertRequestStage(DISCONNECTION.name(), null, idx, null, signal.getId(), MailRequestStage.class, traces.get(idx++));
		var cmd = nMail > 0 ? "EMIT" : null;
		assertRequestUpdate(SUCCESS, cmd, signal.getId(), MailRequestUpdate.class, traces.get(idx));
		//TODO assertMessageTraces
	}
	
	static Message buildMessage(Session session) throws  MessagingException {
        var msg = new MimeMessage(session);
        msg.setFrom(new InternetAddress("sender@test.com"));
        msg.setRecipients(TO, "receiver@test.com");
        msg.setSubject("First mail");
        msg.setText("Hello");
        return msg;
	}

	static void sendMessages(Session session, Message... arr) throws MessagingException {
		var wrp = new TransportWrapper(session.getTransport(), new MailConnectionLifecycleTracer());
		wrp.connect();
		if(nonNull(arr)) {
			try {
				for(var msg : arr) {
					wrp.sendMessage(msg, msg.getAllRecipients());
				}
			}
			finally {
				wrp.close();
			}
		}
	}
	
	static Properties initSmtpProperties(Map<String,Object> map) {
		Properties props = new Properties();
        props.put("mail.smtp.host", HOST);
        props.put("mail.smtp.port", PORT);
        props.putAll(map);
		return props;
	}
}
