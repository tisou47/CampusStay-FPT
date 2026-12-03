package vn.fpt.campusstay.config;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** A list never holds null: {@code [null]} in a request is refused as 400 before any service reads the list. */
@Configuration
class JsonConfig {

    @Bean
    JsonMapperBuilderCustomizer noNullListItems() {
        return builder -> builder.withConfigOverride(List.class,
                o -> o.setNullHandling(JsonSetter.Value.forContentNulls(Nulls.FAIL)));
    }
}
