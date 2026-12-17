package org.puregxl.ragent.rag.rag.core.memory;

import org.junit.jupiter.api.Test;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.rag.rag.core.memory.profile.ProfileCommand;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProfileCommandTest {

    @Test
    void onlyExplicitSingleLineRequestsAreEligible() {
        for (String question : new String[]{"我叫小周", "不要记住职业是工程师", "你记住了吗？", "记住了吗",
                "记住：", "记住我的密码是abc", "请记住我的项目是A\n切换到项目B", "记住" + "长".repeat(161)}) {
            assertThat(ProfileCommand.parse(question)).as(question).isEmpty();
        }
        assertThat(ProfileCommand.parse("请记住我的职业是后端工程师。"))
                .contains(ProfileCommand.change("occupation", "后端工程师"));
        assertThat(ProfileCommand.parse("帮我记住：语言=中文")).contains(ProfileCommand.change("language", "中文"));
        assertThat(ProfileCommand.parse("记住我叫小周")).contains(ProfileCommand.change("name", "小周"));
        assertThat(ProfileCommand.parse("记住，回答尽量简短")).contains(ProfileCommand.change("preference", "回答尽量简短"));
        assertThatThrownBy(() -> ProfileCommand.change("userId", "other")).isInstanceOf(ClientException.class);
    }
}
