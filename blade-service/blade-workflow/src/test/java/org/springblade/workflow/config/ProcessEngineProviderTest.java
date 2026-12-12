package org.springblade.workflow.config;

import org.flowable.engine.ProcessEngine;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** T4-3 引擎拓扑 Provider 单测 */
class ProcessEngineProviderTest {

    @Test
    void allTenantsGetSharedEngineCurrently() {
        ProcessEngine shared = mock(ProcessEngine.class);
        ProcessEngineProvider provider = new ProcessEngineProvider(shared);
        assertSame(shared, provider.engineFor(null));
        assertSame(shared, provider.engineFor("504270"));
        assertSame(shared, provider.engineFor("000000"));
        assertSame(shared, provider.shared());
    }
}
