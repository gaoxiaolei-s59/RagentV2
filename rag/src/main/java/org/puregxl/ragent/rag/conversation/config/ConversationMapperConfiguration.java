package org.puregxl.ragent.rag.conversation.config;

import org.mybatis.spring.annotation.MapperScan;
import org.puregxl.ragent.rag.conversation.mapper.ConversationMapper;
import org.puregxl.ragent.rag.rag.core.memory.mapper.ConversationSummaryMapper;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("pgsql")
@MapperScan(basePackageClasses = {ConversationMapper.class, ConversationSummaryMapper.class})
public class ConversationMapperConfiguration {
}
