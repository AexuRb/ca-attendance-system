package com.ca.attendance.user;

import com.ca.attendance.common.ApiException;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class WebInitialPasswordTest {
    private final WebInitialPassword policy = new WebInitialPassword();

    @Test
    void preservesLeadingZerosAndRecognizesSurnameReadings() {
        assertThat(policy.generate("1004123456", "李华")).isEqualTo("lh123456");
        assertThat(policy.generate("99000001", "单小明")).isEqualTo("sxm000001");
        assertThat(policy.generate("99000001", "解雨")).isEqualTo("xy000001");
    }

    @Test
    void rejectsUnrepresentableInitialsAndShortNumbers() {
        assertThatThrownBy(() -> policy.generate("12345", "李华")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> policy.generate("123456", "李!")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> policy.generate("123456", "-")).isInstanceOf(ApiException.class);
    }
}
