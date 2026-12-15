package org.puregxl.ragent.framework.context;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.puregxl.ragent.framework.exception.ClientException;

import java.util.concurrent.FutureTask;

import static org.junit.jupiter.api.Assertions.*;

class UserContextTest {

    @AfterEach
    void clearContext() {
        UserContext.removeUserContext();
    }

    @Test
    void returnsRawIdOnlyUntilRequestEnds() {
        UserContext.setUserContext(UserInfoDTO.builder().userId("account-01").build());
        assertEquals("account-01", UserContext.getUserId());

        UserContext.removeUserContext();
        assertNull(UserContext.getUserContext());
        assertThrows(ClientException.class, UserContext::getUserId);
    }

    @Test
    void rejectsMissingOrBlankUserId() {
        UserContext.setUserContext(new UserInfoDTO());
        assertThrows(ClientException.class, UserContext::getUserId);
        UserContext.setUserContext(UserInfoDTO.builder().userId("   ").build());
        assertThrows(ClientException.class, UserContext::getUserId);
    }

    @Test
    void workerDoesNotInheritRequestIdentity() throws Exception {
        UserContext.setUserContext(UserInfoDTO.builder().userId("account-02").build());
        FutureTask<UserInfoDTO> worker = new FutureTask<>(UserContext::getUserContext);
        new Thread(worker).start();
        assertNull(worker.get());
        assertEquals("account-02", UserContext.getUserId());
    }
}
