package com.jiangwei.salesAgent.memory;

import com.jiangwei.salesAgent.entity.ChatMemoryEntity;
import com.jiangwei.salesAgent.repository.ChatMemoryRepository;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * MysqlChatMemoryStore 单元测试。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("MysqlChatMemoryStore 测试")
class MysqlChatMemoryStoreTest {

    @Mock
    private ChatMemoryRepository repository;

    private MysqlChatMemoryStore store;

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        store = new MysqlChatMemoryStore(repository);
    }

    @Test
    @DisplayName("getMessages: 数据库无记录时返回空列表")
    void testGetMessages_NotFound() {
        when(repository.findBySessionId("session-x")).thenReturn(Optional.empty());

        List<ChatMessage> messages = store.getMessages("session-x");
        assertNotNull(messages);
        assertTrue(messages.isEmpty());
    }

    @Test
    @DisplayName("getMessages: 反序列化失败时返回空列表（不抛异常）")
    void testGetMessages_DeserializeError() {
        ChatMemoryEntity entity = new ChatMemoryEntity();
        entity.setSessionId("session-bad");
        entity.setMessages("not a valid json");
        when(repository.findBySessionId("session-bad")).thenReturn(Optional.of(entity));

        List<ChatMessage> messages = store.getMessages("session-bad");
        assertNotNull(messages);
        assertTrue(messages.isEmpty());
    }

    @Test
    @DisplayName("updateMessages: 新建记录（数据库不存在 sessionId）")
    void testUpdateMessages_NewRecord() {
        when(repository.findBySessionId("session-new")).thenReturn(Optional.empty());
        when(repository.save(any(ChatMemoryEntity.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        List<ChatMessage> msgs = List.of(UserMessage.from("hello"), AiMessage.from("hi"));
        store.updateMessages("session-new", msgs);

        ArgumentCaptor<ChatMemoryEntity> captor = ArgumentCaptor.forClass(ChatMemoryEntity.class);
        verify(repository, times(1)).save(captor.capture());
        ChatMemoryEntity saved = captor.getValue();
        assertNotNull(saved.getMessages());
    }

    @Test
    @DisplayName("updateMessages: 更新已有记录")
    void testUpdateMessages_Existing() {
        ChatMemoryEntity existing = new ChatMemoryEntity();
        existing.setId(1L);
        existing.setSessionId("session-1");
        existing.setMessages("[]");
        when(repository.findBySessionId("session-1")).thenReturn(Optional.of(existing));
        when(repository.save(any(ChatMemoryEntity.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        List<ChatMessage> msgs = List.of(UserMessage.from("hello"));
        store.updateMessages("session-1", msgs);

        verify(repository, times(1)).save(existing);
        assertNotNull(existing.getMessages());
    }

    @Test
    @DisplayName("deleteMessages: 调用 repository.deleteBySessionId")
    void testDeleteMessages() {
        store.deleteMessages("session-del");
        verify(repository, times(1)).deleteBySessionId("session-del");
    }

    @Test
    @DisplayName("getMessages: memoryId 非字符串也能 toString 处理")
    void testGetMessages_NonStringId() {
        when(repository.findBySessionId("42")).thenReturn(Optional.empty());
        List<ChatMessage> result = store.getMessages(42);
        assertTrue(result.isEmpty());
    }
}
