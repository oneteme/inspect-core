package org.usf.inspect.ldap;

import static com.unboundid.ldap.listener.InMemoryListenerConfig.createLDAPConfig;
import static java.time.Instant.now;
import static java.util.Objects.isNull;
import static java.util.Objects.nonNull;
import static javax.naming.Context.INITIAL_CONTEXT_FACTORY;
import static javax.naming.Context.PROVIDER_URL;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.usf.inspect.DirAction.CONNECTION;
import static org.usf.inspect.DirAction.DISCONNECTION;
import static org.usf.inspect.DirAction.EXECUTE;
import static org.usf.inspect.DirCommand.LIST;
import static org.usf.inspect.core.DualEventTracer.APP_ERROR;
import static org.usf.inspect.core.DualEventTracer.CNX_REFUSED;
import static org.usf.inspect.core.DualEventTracer.CNX_UNKNOWN_HOST;
import static org.usf.inspect.core.DualEventTracer.SUCCESS;
import static org.usf.inspect.core.TestTraceHub.getTraces;
import static org.usf.inspect.core.TraceAssertions.assertChronologicalTraces;
import static org.usf.inspect.core.TraceAssertions.assertExceptionTrace;
import static org.usf.inspect.core.TraceAssertions.assertRequestSignal;
import static org.usf.inspect.core.TraceAssertions.assertRequestStage;
import static org.usf.inspect.core.TraceAssertions.assertRequestUpdate;

import java.util.Hashtable;
import java.util.List;

import javax.naming.CommunicationException;
import javax.naming.NamingException;
import javax.naming.directory.InitialDirContext;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.usf.inspect.DirectoryRequestSignal;
import org.usf.inspect.DirectoryRequestStage;
import org.usf.inspect.DirectoryRequestUpdate;
import org.usf.inspect.EntrySource;
import org.usf.inspect.EventTrace;
import org.usf.inspect.StagePayload;
import org.usf.inspect.core.TestTraceHub;

import com.unboundid.ldap.listener.InMemoryDirectoryServer;
import com.unboundid.ldap.listener.InMemoryDirectoryServerConfig;

/**
 * 
 * @author u$f
 *
 */
@ExtendWith(TestTraceHub.class)
class DirContextWrapperTest {
	
	private static final String HOST = "localhost";
	
	private final InMemoryDirectoryServer server = setup();
	private final DirectoryConnectionLifecycleTracer listener = new DirectoryConnectionLifecycleTracer();
	
    @BeforeEach
    void setUp() throws Exception {
        server.startListening();
    }

    @AfterEach
    void tearDown() {
        server.shutDown(true);
    }

	@ParameterizedTest
	@EntrySource({
		"scheme=ldp,status=" + APP_ERROR,
		"host=web.invalid,status=" + CNX_UNKNOWN_HOST,
		"port=1234,status=" + CNX_REFUSED
	})
	void test_connection_failure(int status, String scheme, String host, Integer port) {
		testConnectError(status, buildUrl(scheme, host, port));
	}
    
	void testConnectError(int status, String url) {
		var before = now();
		assertThrows(NamingException.class, ()-> buildDirContext(url));
        var after = now();
        
        assertConnectionFailedTraces(status, null, null, 0, getTraces());
		assertChronologicalTraces(before, after, getTraces());
	}
	
	static void assertConnectionFailedTraces(int status, String scheme, String host, int port, List<EventTrace> traces) {
		assertEquals(4, traces.size());
		int idx=0;

		var sgn = assertRequestSignal(scheme, host, port, null, DirectoryRequestSignal.class, traces.get(idx++));
		assertRequestStage(CONNECTION.name(), null, idx, null, sgn.getId(), DirectoryRequestStage.class, traces.get(idx++));
		assertExceptionTrace(idx-1, sgn.getId(), traces.get(idx++));
		assertRequestUpdate(status, null, sgn.getId(), DirectoryRequestUpdate.class, traces.get(idx));
	}
    
    @Test
//    @RepeatedTest(value = 100)
    void test_request_success() throws NamingException {
    	var before = now();
        var dir = assertDoesNotThrow(()-> buildDirContext(buildUrl(null, null, null)));
        try {
        	assertDoesNotThrow(()-> dir.list("dc=jarvis,dc=usf"));
        }
        finally {
			dir.close();
		}
        var after = now();
        
        assertRequestTraces(server.getListenPort(), new StagePayload(new String[] {"dc=jarvis,dc=usf"}, null), getTraces());
		assertChronologicalTraces(before, after, getTraces());
    }
    
	static void assertRequestTraces(int port, StagePayload sp, List<EventTrace> traces){
		assertEquals(5, traces.size());
		var idx = 0;
		var signal = assertRequestSignal("ldap", HOST, port, null, DirectoryRequestSignal.class, traces.get(idx++));
		assertRequestStage(CONNECTION.name(), null, idx, null, signal.getId(), DirectoryRequestStage.class, traces.get(idx++));
		assertRequestStage(EXECUTE.name(), LIST.name(), idx, sp, signal.getId(), DirectoryRequestStage.class, traces.get(idx++));
		assertRequestStage(DISCONNECTION.name(), null, idx, null, signal.getId(), DirectoryRequestStage.class, traces.get(idx++));
		assertRequestUpdate(SUCCESS, "READ", signal.getId(), DirectoryRequestUpdate.class, traces.get(idx));
	}
	
	String buildUrl(String scheme, String host, Integer port) {
		if(isNull(scheme)) {
			scheme = "ldap";
		}
		if(isNull(host)) {
			host = HOST;
		}
		return scheme + "://" + host +  ":" + (nonNull(port) ? port : server.getListenPort()) + "/";
	}
    
    DirContextWrapper buildDirContext(String url) throws NamingException {
        var env = new Hashtable<String, Object>();
        env.put(INITIAL_CONTEXT_FACTORY, "com.sun.jndi.ldap.LdapCtxFactory");
        env.put(PROVIDER_URL, url);
//        env.put(SECURITY_AUTHENTICATION, "simple");
//        env.put(Context.SECURITY_PRINCIPAL, ADMIN_DN);
//        env.put(Context.SECURITY_CREDENTIALS, PASSWORD);
        return new DirContextWrapper(listener, ()-> new InitialDirContext(env));
    }
    
    static InMemoryDirectoryServer setup() {
    	try {
            var config = new InMemoryDirectoryServerConfig("dc=jarvis,dc=usf");
            config.setListenerConfigs(createLDAPConfig("default", 0)); 
            
            var server = new InMemoryDirectoryServer(config);

        	server.add("dn: dc=jarvis,dc=usf", "objectClass: top", "objectClass: domain", "dc: jarvis");
            server.add("dn: uid=u$f,dc=jarvis,dc=usf", 
                       "objectClass: inetOrgPerson", 
                       "uid: u$f", 
                       "cn: Usf User", 
                       "sn: Usf", 
                       "userPassword: secretpassword");
            return server;
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
    }
}
