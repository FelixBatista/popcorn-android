// SPDX-License-Identifier: GPL-3.0-or-later
package com.github.se_bastiaan.torrentstreamserver.nanohttpd;

import static org.junit.Assert.*;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class StreamingHttpResponseTest {
    private static String line(BufferedInputStream input) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int next;
        while ((next = input.read()) != -1) {
            if (next == '\n') return bytes.toString(StandardCharsets.US_ASCII.name()).replace("\r", "");
            if (bytes.size() > 4096) fail("Invalid HTTP line");
            bytes.write(next);
        }
        throw new AssertionError("Unexpected end of HTTP response");
    }

    private static Map<String, List<String>> headers(BufferedInputStream input, int status) throws Exception {
        String first = line(input);
        assertTrue("Invalid status line: " + first, first.startsWith("HTTP/1.1 " + status + " "));
        Map<String, List<String>> headers = new HashMap<>();
        String current;
        while (!(current = line(input)).isEmpty()) {
            int colon = current.indexOf(':');
            assertTrue("Invalid header: " + current, colon > 0);
            String name = current.substring(0, colon).toLowerCase(Locale.ROOT);
            headers.computeIfAbsent(name, ignored -> new ArrayList<>()).add(current.substring(colon + 1).trim());
        }
        return headers;
    }

    private static byte[] body(BufferedInputStream input, Map<String, List<String>> headers) throws Exception {
        List<String> lengths = headers.get("content-length");
        assertNotNull(lengths);
        assertEquals("Content-Length must occur only once", 1, lengths.size());
        byte[] bytes = new byte[Integer.parseInt(lengths.get(0))];
        new DataInputStream(input).readFully(bytes);
        return bytes;
    }

    private static void request(OutputStream output, String request) throws Exception {
        output.write((request + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        output.flush();
    }

    @Test public void headDoesNotCorruptFollowingSubtitleAndRanges() throws Exception {
        File subtitle = File.createTempFile("stream-subtitle-", ".srt");
        byte[] text = "subtitle content".getBytes(StandardCharsets.UTF_8);
        Files.write(subtitle.toPath(), text);
        AtomicInteger videoReads = new AtomicInteger();
        AtomicInteger videoCloses = new AtomicInteger();
        CountDownLatch videoClosed = new CountDownLatch(1);
        SimpleWebServer server = new SimpleWebServer("127.0.0.1", 0, true) {
            @Override public Response serve(IHTTPSession session) {
                if (session.getUri().equals("/video.mp4")) {
                    byte[] video = new byte[16384];
                    ByteArrayInputStream stream = new ByteArrayInputStream(video) {
                        @Override public synchronized int read(byte[] b, int off, int len) {
                            videoReads.incrementAndGet();
                            return super.read(b, off, len);
                        }
                        @Override public void close() { videoCloses.incrementAndGet(); videoClosed.countDown(); }
                    };
                    Response response = newFixedLengthResponse(Response.Status.OK, "video/mp4", stream, video.length);
                    response.addHeader("Content-Length", Integer.toString(video.length));
                    return response;
                }
                return serveFile(session.getUri(), session.getHeaders(), subtitle, "application/x-subrip");
            }
        };
        try {
            server.start();
            try (Socket socket = new Socket("127.0.0.1", server.getListeningPort())) {
                socket.setSoTimeout(5000);
                BufferedInputStream input = new BufferedInputStream(socket.getInputStream());
                OutputStream output = socket.getOutputStream();
                request(output, "HEAD /video.mp4 HTTP/1.1\r\nHost: localhost");
                Map<String, List<String>> head = headers(input, 200);
                assertEquals(List.of("16384"), head.get("content-length"));
                request(output, "GET /subtitle.srt HTTP/1.1\r\nHost: localhost");
                assertArrayEquals(text, body(input, headers(input, 200)));
                assertEquals(0, videoReads.get());
                assertTrue("HEAD stream was not closed", videoClosed.await(5, TimeUnit.SECONDS));
                assertEquals(1, videoCloses.get());
                request(output, "GET /subtitle.srt HTTP/1.1\r\nHost: localhost\r\nRange: bytes=-4");
                Map<String, List<String>> range = headers(input, 206);
                assertEquals(List.of("bytes 12-15/16"), range.get("content-range"));
                assertArrayEquals("tent".getBytes(StandardCharsets.UTF_8), body(input, range));
                request(output, "GET /subtitle.srt HTTP/1.1\r\nHost: localhost\r\nRange: bytes=16-\r\nConnection: close");
                Map<String, List<String>> invalid = headers(input, 416);
                assertEquals(List.of("bytes */16"), invalid.get("content-range"));
                assertArrayEquals(new byte[0], body(input, invalid));
            }
        } finally {
            server.stop();
            Files.deleteIfExists(subtitle.toPath());
        }
    }
}
