package com.nominori.dbms.websocket;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import com.nominori.dbms.api.CommandResult;

import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.util.Locale;

/** Writes command results as JSON without building an object tree first. */
final class JsonResponse {
    private static final JsonFactory JSON = new JsonFactory();
    private static final String OK = write(CommandResult.ok());

    private JsonResponse() {
    }

    static String of(CommandResult result) {
        return result.code() == CommandResult.Code.OK ? OK : write(result);
    }

    private static String write(CommandResult result) {
        StringWriter text = new StringWriter();
        try (JsonGenerator json = JSON.createGenerator(text)) {
            json.writeStartObject();
            json.writeBooleanField("ok", result.success());
            json.writeStringField("code", result.code().name());
            if (result.key() != null) json.writeStringField("key", result.key());
            if (result.value() != null) {
                json.writeStringField("type", result.value().type().name().toLowerCase(Locale.ROOT));
                json.writeFieldName("value");
                switch (result.value().value()) {
                    case String string -> json.writeString(string);
                    case Integer number -> json.writeNumber(number);
                    case Long number -> json.writeNumber(number);
                    case Double number -> json.writeNumber(number);
                    case Boolean flag -> json.writeBoolean(flag);
                    default -> throw new IllegalStateException("Unsupported value type");
                }
            }
            if (result.message() != null) json.writeStringField("message", result.message());
            json.writeEndObject();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return text.toString();
    }
}
