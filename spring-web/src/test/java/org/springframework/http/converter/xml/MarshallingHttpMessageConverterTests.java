/*
 * Copyright 2002-2013 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.springframework.http.converter.xml;

import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;

import org.junit.Before;
import org.junit.Test;
import org.springframework.http.MediaType;
import org.springframework.http.MockHttpInputMessage;
import org.springframework.http.MockHttpOutputMessage;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.oxm.Marshaller;
import org.springframework.oxm.Unmarshaller;

import static org.junit.Assert.*;
import static org.mockito.BDDMockito.*;

/**
 * @author Arjen Poutsma
 */
public class MarshallingHttpMessageConverterTests {

	private MarshallingHttpMessageConverter converter;

	private Marshaller marshaller;

	private Unmarshaller unmarshaller;

	@Before
	public void setUp() {
		marshaller = mock(Marshaller.class);
		unmarshaller = mock(Unmarshaller.class);
		converter = new MarshallingHttpMessageConverter(marshaller, unmarshaller);
	}

	@Test
	public void read() throws Exception {
		String body = "<root>Hello World</root>";
		MockHttpInputMessage inputMessage = new MockHttpInputMessage(body.getBytes("UTF-8"));

		given(unmarshaller.unmarshal(isA(StreamSource.class))).willReturn(body);

		String result = (String) converter.read(Object.class, inputMessage);
		assertEquals("Invalid result", body, result);
	}

	// CVE-2014-0225 / CVE-2015-3192

	@Test
	public void readWithExternalEntityRejected() throws Exception {
		String body = "<?xml version=\"1.0\"?><!DOCTYPE root [<!ENTITY ext SYSTEM \"file:///etc/passwd\">]>" +
				"<root>&ext;</root>";
		assertRejected(body);
	}

	@Test
	public void readWithExternalDtdRejected() throws Exception {
		assertRejected("<!DOCTYPE root SYSTEM \"http://localhost:1/evil.dtd\"><root>Hello World</root>");
	}

	@Test
	public void readWithEntityExpansionRejected() throws Exception {
		String body = "<!DOCTYPE root [<!ENTITY lol \"lol\"><!ENTITY lol1 \"&lol;&lol;&lol;&lol;&lol;\">]>" +
				"<root>&lol1;</root>";
		assertRejected(body);
	}

	@Test
	public void readWithCommentsBeforeRoot() throws Exception {
		String body = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><!-- comment --><?pi data?><root>Hello World</root>";
		MockHttpInputMessage inputMessage = new MockHttpInputMessage(body.getBytes("UTF-8"));
		given(unmarshaller.unmarshal(isA(StreamSource.class))).willReturn(body);

		assertEquals(body, converter.read(Object.class, inputMessage));
	}

	@Test
	public void readWithDtdSupported() throws Exception {
		String body = "<!DOCTYPE root [<!ENTITY hello \"Hello World\">]><root>&hello;</root>";
		MockHttpInputMessage inputMessage = new MockHttpInputMessage(body.getBytes("UTF-8"));
		given(unmarshaller.unmarshal(isA(StreamSource.class))).willReturn(body);

		converter.setSupportDtd(true);
		assertEquals(body, converter.read(Object.class, inputMessage));
	}

	private void assertRejected(String body) throws Exception {
		MockHttpInputMessage inputMessage = new MockHttpInputMessage(body.getBytes("UTF-8"));
		given(unmarshaller.unmarshal(isA(StreamSource.class))).willReturn(body);
		try {
			converter.read(Object.class, inputMessage);
			fail("HttpMessageNotReadableException expected");
		}
		catch (HttpMessageNotReadableException ex) {
			// expected
		}
		verifyZeroInteractions(unmarshaller);
	}

	@Test
	public void write() throws Exception {
		String body = "<root>Hello World</root>";
		MockHttpOutputMessage outputMessage = new MockHttpOutputMessage();

		converter.write(body, null, outputMessage);
		assertEquals("Invalid content-type", new MediaType("application", "xml"),
				outputMessage.getHeaders().getContentType());
		verify(marshaller).marshal(eq(body), isA(StreamResult.class));
	}
}
