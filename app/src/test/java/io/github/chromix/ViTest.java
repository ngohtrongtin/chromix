package io.github.chromix;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public final class ViTest {
    @Test public void knownChineseUiStringsAreVietnamese() {
        assertEquals("Chặn quảng cáo", Vi.t("广告拦截"));
        assertEquals("Script người dùng", Vi.t("用户脚本"));
        assertEquals("Cài đặt", Vi.t("设置"));
    }

    @Test public void defaultScriptUpdateHintIsVietnamese() {
        assertEquals("Kéo xuống hoặc bấm để kiểm tra cập nhật", Vi.t("下拉或点击检查更新"));
    }

    @Test public void unknownTextIsPreserved() {
        assertEquals("Hello", Vi.t("Hello"));
        assertEquals("", Vi.t(""));
        assertNull(Vi.t(null));
    }
}
