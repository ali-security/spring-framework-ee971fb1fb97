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

import java.io.IOException;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.util.UrlPathHelper;

/**
 * {@link ServerHttpResponse} implementation that is based on a {@link HttpServletResponse}.
 *
 * @author Arjen Poutsma
 * @since 3.0
 */
public class ServletServerHttpResponse implements ServerHttpResponse {

	/*
	 * Reflected File Download (RFD) protection, a standalone adaptation of the guard that
	 * spring-webmvc's AbstractMessageConverterMethodProcessor applies from 3.2.15 on (CVE-2015-5211).
	 */

	/* Set by ContentNegotiationManager#resolveMediaTypes: its registered file extensions. */
	private static final String NEGOTIATED_FILE_EXTENSIONS_ATTRIBUTE =
			"org.springframework.web.accept.ContentNegotiationManager.registeredFileExtensions";

	/* HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE (spring-webmvc) */
	private static final String BEST_MATCHING_PATTERN_ATTRIBUTE =
			"org.springframework.web.servlet.HandlerMapping.bestMatchingPattern";

	/* HandlerMapping.PRODUCIBLE_MEDIA_TYPES_ATTRIBUTE (spring-webmvc) */
	private static final String PRODUCIBLE_MEDIA_TYPES_ATTRIBUTE =
			"org.springframework.web.servlet.HandlerMapping.producibleMediaTypes";

	/* Full, encoded request URI: unlike setRemoveSemicolonContent(false) it keeps ";jsessionid=" too */
	private static final UrlPathHelper RAW_URL_PATH_HELPER = new UrlPathHelper() {

		@Override
		public String removeSemicolonContent(String requestUri) {
			return requestUri;
		}
	};

	private static final UrlPathHelper DECODING_URL_PATH_HELPER = new UrlPathHelper();

	static {
		RAW_URL_PATH_HELPER.setUrlDecode(false);
	}

	/* Extensions associated with the built-in message converters */
	private static final Set<String> WHITELISTED_EXTENSIONS = new HashSet<String>(Arrays.asList(
			"txt", "text", "json", "xml", "atom", "rss", "png", "jpe", "jpeg", "jpg", "gif", "wbmp", "bmp"));


	private final HttpServletResponse servletResponse;

	private final HttpHeaders headers = new HttpHeaders();

	private boolean headersWritten = false;


	/**
	 * Construct a new instance of the ServletServerHttpResponse based on the given {@link HttpServletResponse}.
	 * @param servletResponse the servlet response
	 */
	public ServletServerHttpResponse(HttpServletResponse servletResponse) {
		Assert.notNull(servletResponse, "'servletResponse' must not be null");
		this.servletResponse = servletResponse;
	}


	/**
	 * Return the {@code HttpServletResponse} this object is based on.
	 */
	public HttpServletResponse getServletResponse() {
		return this.servletResponse;
	}

	public void setStatusCode(HttpStatus status) {
		this.servletResponse.setStatus(status.value());
	}

	public HttpHeaders getHeaders() {
		return (this.headersWritten ? HttpHeaders.readOnlyHttpHeaders(this.headers) : this.headers);
	}

	public OutputStream getBody() throws IOException {
		writeHeaders();
		return this.servletResponse.getOutputStream();
	}

	public void close() {
		writeHeaders();
	}

	private void writeHeaders() {
		if (!this.headersWritten) {
			addContentDispositionHeader();
			for (Map.Entry<String, List<String>> entry : this.headers.entrySet()) {
				String headerName = entry.getKey();
				for (String headerValue : entry.getValue()) {
					this.servletResponse.addHeader(headerName, headerValue);
				}
			}
			// HttpServletResponse exposes some headers as properties: we should include those if not already present
			if (this.servletResponse.getContentType() == null && this.headers.getContentType() != null) {
				this.servletResponse.setContentType(this.headers.getContentType().toString());
			}
			if (this.servletResponse.getCharacterEncoding() == null && this.headers.getContentType() != null &&
					this.headers.getContentType().getCharSet() != null) {
				this.servletResponse.setCharacterEncoding(this.headers.getContentType().getCharSet().name());
			}
			this.headersWritten = true;
		}
	}

	/**
	 * Check if the path has a file extension and whether the extension is either
	 * whitelisted or registered with the {@code ContentNegotiationManager} that
	 * negotiated this response. If not add a 'Content-Disposition' header with a safe
	 * file name ("f.txt") to prevent RFD exploits.
	 * <p>Applies only to responses whose content type was negotiated by a
	 * {@code ContentNegotiationManager} for the current request, which is what
	 * {@code @ResponseBody} and {@code HttpEntity} return values go through.
	 */
	private void addContentDispositionHeader() {
		if (this.headers.containsKey("Content-Disposition") ||
				this.servletResponse.containsHeader("Content-Disposition")) {
			return;
		}
		RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
		if (!(attributes instanceof ServletRequestAttributes)) {
			return;
		}
		HttpServletRequest servletRequest = ((ServletRequestAttributes) attributes).getRequest();
		Object registered = servletRequest.getAttribute(NEGOTIATED_FILE_EXTENSIONS_ATTRIBUTE);
		if (!(registered instanceof Collection)) {
			return;
		}

		String requestUri = RAW_URL_PATH_HELPER.getOriginatingRequestUri(servletRequest);

		int index = requestUri.lastIndexOf('/') + 1;
		String filename = requestUri.substring(index);
		String pathParams = "";

		index = filename.indexOf(';');
		if (index != -1) {
			pathParams = filename.substring(index);
			filename = filename.substring(0, index);
		}

		filename = DECODING_URL_PATH_HELPER.decodeRequestString(servletRequest, filename);
		String ext = StringUtils.getFilenameExtension(filename);

		pathParams = DECODING_URL_PATH_HELPER.decodeRequestString(servletRequest, pathParams);
		String extInPathParams = StringUtils.getFilenameExtension(pathParams);

		Collection<?> registeredExtensions = (Collection<?>) registered;
		if (!safeExtension(servletRequest, registeredExtensions, ext) ||
				!safeExtension(servletRequest, registeredExtensions, extInPathParams)) {
			this.headers.add("Content-Disposition", "inline;filename=f.txt");
		}
	}

	private static boolean safeExtension(HttpServletRequest request, Collection<?> registeredExtensions,
			String extension) {

		if (!StringUtils.hasText(extension)) {
			return true;
		}
		extension = extension.toLowerCase(Locale.ENGLISH);
		if (WHITELISTED_EXTENSIONS.contains(extension) || registeredExtensions.contains(extension)) {
			return true;
		}
		Object pattern = request.getAttribute(BEST_MATCHING_PATTERN_ATTRIBUTE);
		if (pattern instanceof String && ((String) pattern).endsWith("." + extension)) {
			return true;
		}
		if (extension.equals("html")) {
			Object mediaTypes = request.getAttribute(PRODUCIBLE_MEDIA_TYPES_ATTRIBUTE);
			if (mediaTypes instanceof Collection && ((Collection<?>) mediaTypes).contains(MediaType.TEXT_HTML)) {
				return true;
			}
		}
		return false;
	}

}
