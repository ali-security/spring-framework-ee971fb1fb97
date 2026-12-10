/*
 * Copyright 2002-2012 the original author or authors.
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

package org.springframework.http.server;

import java.nio.charset.Charset;
import java.util.Collections;
import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.test.MockHttpServletRequest;
import org.springframework.mock.web.test.MockHttpServletResponse;
import org.springframework.util.FileCopyUtils;
import org.springframework.web.accept.ContentNegotiationManager;
import org.springframework.web.accept.ContentNegotiationManagerFactoryBean;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.util.WebUtils;

import static org.junit.Assert.*;

/**
 * @author Arjen Poutsma
 */
public class ServletServerHttpResponseTests {

	private ServletServerHttpResponse response;

	private MockHttpServletResponse mockResponse;

	@Before
	public void create() throws Exception {
		mockResponse = new MockHttpServletResponse();
		response = new ServletServerHttpResponse(mockResponse);
	}

	@Test
	public void setStatusCode() throws Exception {
		response.setStatusCode(HttpStatus.NOT_FOUND);
		assertEquals("Invalid status code", 404, mockResponse.getStatus());
	}

	@Test
	public void getHeaders() throws Exception {
		HttpHeaders headers = response.getHeaders();
		String headerName = "MyHeader";
		String headerValue1 = "value1";
		headers.add(headerName, headerValue1);
		String headerValue2 = "value2";
		headers.add(headerName, headerValue2);
		headers.setContentType(new MediaType("text", "plain", Charset.forName("UTF-8")));

		response.close();
		assertTrue("Header not set", mockResponse.getHeaderNames().contains(headerName));
		List headerValues = mockResponse.getHeaders(headerName);
		assertTrue("Header not set", headerValues.contains(headerValue1));
		assertTrue("Header not set", headerValues.contains(headerValue2));
		assertEquals("Invalid Content-Type", "text/plain;charset=UTF-8", mockResponse.getHeader("Content-Type"));
		assertEquals("Invalid Content-Type", "text/plain;charset=UTF-8", mockResponse.getContentType());
		assertEquals("Invalid Content-Type", "UTF-8", mockResponse.getCharacterEncoding());
	}

	@Test
	public void getBody() throws Exception {
		byte[] content = "Hello World".getBytes("UTF-8");
		FileCopyUtils.copy(content, response.getBody());

		assertArrayEquals("Invalid content written", content, mockResponse.getContentAsByteArray());
	}
	@After
	public void resetRequestContextHolder() {
		RequestContextHolder.resetRequestAttributes();
	}

	// CVE-2015-5211: cases of upstream RequestResponseBodyMethodProcessorTests#addContentDispositionHeader

	@Test
	public void addContentDispositionHeader() throws Exception {
		ContentNegotiationManagerFactoryBean factory = new ContentNegotiationManagerFactoryBean();
		factory.addMediaType("pdf", new MediaType("application", "pdf"));
		factory.afterPropertiesSet();
		ContentNegotiationManager manager = factory.getObject();

		assertContentDisposition(manager, false, "/hello.json", "whitelisted extension");
		assertContentDisposition(manager, false, "/hello.pdf", "registered extension");
		assertContentDisposition(manager, true, "/hello.dataless", "unknown extension");

		// path parameters
		assertContentDisposition(manager, false, "/hello.json;a=b", "path param shouldn't cause issue");
		assertContentDisposition(manager, true, "/hello.json;a=b;setup.dataless", "unknown ext in path params");
		assertContentDisposition(manager, true, "/hello.dataless;a=b;setup.json", "unknown ext in filename");
		assertContentDisposition(manager, false, "/hello.json;a=b;setup.json", "whitelisted extensions");

		// encoded dot
		assertContentDisposition(manager, true, "/hello%2Edataless;a=b;setup.json", "encoded dot in filename");
		assertContentDisposition(manager, true, "/hello.json;a=b;setup%2Edataless", "encoded dot in path params");
		assertContentDisposition(manager, true, "/hello.dataless%3Bsetup.bat", "encoded dot in path params");

		// CVE-2020-5421: a jsessionid path parameter must not hide an extension
		assertContentDisposition(manager, true, "/hello.json;jsessionid=setup.bat", "unknown ext in jsessionid");
		assertContentDisposition(manager, true, "/hello.json;JSESSIONID=setup.bat", "unknown ext in JSESSIONID");

		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/bonjour");
		request.setAttribute(WebUtils.FORWARD_REQUEST_URI_ATTRIBUTE, "/hello.bat");
		assertContentDisposition(manager, true, request, "forwarded URL");

		request = new MockHttpServletRequest("GET", "/hello.bat");
		request.setAttribute("org.springframework.web.servlet.HandlerMapping.bestMatchingPattern", "/{name}.bat");
		assertContentDisposition(manager, false, request, "extension in the mapped pattern");

		request = new MockHttpServletRequest("GET", "/hello.html");
		request.setAttribute("org.springframework.web.servlet.HandlerMapping.producibleMediaTypes",
				Collections.singleton(MediaType.TEXT_HTML));
		assertContentDisposition(manager, false, request, "html when text/html is producible");
		assertContentDisposition(manager, true, "/hello.html", "html otherwise");
	}

	@Test
	public void addContentDispositionHeaderKeepsExistingHeader() throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/hello.bat");
		bindNegotiatedRequest(new ContentNegotiationManager(), request);
		response.getHeaders().add("Content-Disposition", "attachment;filename=hello.bat");
		response.getBody();
		assertEquals("attachment;filename=hello.bat", mockResponse.getHeader("Content-Disposition"));
	}

	@Test
	public void noContentDispositionHeaderWithoutContentNegotiation() throws Exception {
		RequestContextHolder.setRequestAttributes(
				new ServletRequestAttributes(new MockHttpServletRequest("GET", "/hello.bat")));
		response.getBody();
		assertNull(mockResponse.getHeader("Content-Disposition"));
	}

	private void assertContentDisposition(ContentNegotiationManager manager, boolean expectContentDisposition,
			String requestUri, String comment) throws Exception {

		assertContentDisposition(manager, expectContentDisposition,
				new MockHttpServletRequest("GET", requestUri), comment);
	}

	private void assertContentDisposition(ContentNegotiationManager manager, boolean expectContentDisposition,
			MockHttpServletRequest request, String comment) throws Exception {

		MockHttpServletResponse servletResponse = new MockHttpServletResponse();
		bindNegotiatedRequest(manager, request);
		FileCopyUtils.copy("body".getBytes("UTF-8"), new ServletServerHttpResponse(servletResponse).getBody());

		String header = servletResponse.getHeader("Content-Disposition");
		if (expectContentDisposition) {
			assertEquals("Expected 'Content-Disposition' header. Use case: '" + comment + "'",
					"inline;filename=f.txt", header);
		}
		else {
			assertNull("Did not expect 'Content-Disposition' header. Use case: '" + comment + "'", header);
		}
	}

	private void bindNegotiatedRequest(ContentNegotiationManager manager, MockHttpServletRequest request)
			throws Exception {

		RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
		manager.resolveMediaTypes(new ServletWebRequest(request));
	}

}
