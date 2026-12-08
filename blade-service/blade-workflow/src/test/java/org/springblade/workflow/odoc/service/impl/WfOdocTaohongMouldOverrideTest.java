package org.springblade.workflow.odoc.service.impl;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springblade.formmode.feign.IFormmodeClient;
import org.springblade.workflow.entity.WfInstance;
import org.springblade.workflow.entity.WfProcessNode;
import org.springblade.workflow.mapper.WfInstanceMapper;
import org.springblade.workflow.mapper.WfProcessNodeMapper;
import org.springblade.workflow.odoc.compose.IOdocComposeEngine;
import org.springblade.workflow.odoc.entity.WfOdocDoc;
import org.springblade.workflow.odoc.entity.WfOdocProcessSet;
import org.springblade.workflow.odoc.mapper.WfOdocMouldFieldMapMapper;
import org.springblade.workflow.odoc.mapper.WfOdocProcessSetMapper;
import org.springblade.workflow.odoc.service.IWfOdocDocService;
import org.springblade.workflow.odoc.service.IWfOdocMouldService;
import org.springblade.workflow.odoc.store.IOdocFileStore;
import org.springblade.workflow.resolver.WfBpmnExtensionReader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * E9 节点级套红模板覆盖优先级单测：
 * 节点级（BPMN 权威） > 用户手选 mouldId > 流程级默认。
 */
class WfOdocTaohongMouldOverrideTest {

	private final IWfOdocDocService docService = mock(IWfOdocDocService.class);
	private final IWfOdocMouldService mouldService = mock(IWfOdocMouldService.class);
	private final WfOdocMouldFieldMapMapper fieldMapMapper = mock(WfOdocMouldFieldMapMapper.class);
	private final WfOdocProcessSetMapper processSetMapper = mock(WfOdocProcessSetMapper.class);
	private final IOdocComposeEngine composeEngine = mock(IOdocComposeEngine.class);
	private final IOdocFileStore fileStore = mock(IOdocFileStore.class);
	private final IFormmodeClient formmodeClient = mock(IFormmodeClient.class);
	private final WfInstanceMapper instanceMapper = mock(WfInstanceMapper.class);
	private final WfBpmnExtensionReader bpmnReader = mock(WfBpmnExtensionReader.class);
	private final WfProcessNodeMapper nodeMapper = mock(WfProcessNodeMapper.class);

	private final WfOdocTaohongServiceImpl service = new WfOdocTaohongServiceImpl(
		docService, mouldService, fieldMapMapper, processSetMapper, composeEngine, fileStore,
		formmodeClient, instanceMapper, bpmnReader, nodeMapper);

	private WfOdocDoc doc() {
		WfOdocDoc d = new WfOdocDoc();
		d.setId(100L);
		d.setDefId(9L);
		d.setInstanceId(1L);
		return d;
	}

	private WfInstance inst() {
		WfInstance i = new WfInstance();
		i.setId(1L);
		i.setDefId(9L);
		i.setCurrentNodeKey("approve");
		return i;
	}

	@Test
	@DisplayName("节点级模板覆盖用户手选 mouldId")
	void nodeOverridesRequested() {
		when(instanceMapper.selectById(1L)).thenReturn(inst());
		WfProcessNode node = new WfProcessNode();
		node.setNodeKey("approve");
		node.setExtJson("{\"settings\":{\"odoc\":{\"taohongMouldId\":\"777\"}}}");
		when(bpmnReader.node(9L, "approve")).thenReturn(node);
		assertEquals(Long.valueOf(777L), service.resolveMouldId(doc(), 555L));
	}

	@Test
	@DisplayName("节点未配模板 → 用用户手选 mouldId")
	void requestedWhenNodeEmpty() {
		when(instanceMapper.selectById(1L)).thenReturn(inst());
		WfProcessNode node = new WfProcessNode();
		node.setNodeKey("approve");
		when(bpmnReader.node(9L, "approve")).thenReturn(node);
		assertEquals(Long.valueOf(555L), service.resolveMouldId(doc(), 555L));
	}

	@Test
	@DisplayName("节点模板ID非法 → 显式抛异常（不做兜底静默回落）")
	void invalidNodeIdThrows() {
		when(instanceMapper.selectById(1L)).thenReturn(inst());
		WfProcessNode node = new WfProcessNode();
		node.setNodeKey("approve");
		node.setExtJson("{\"settings\":{\"odoc\":{\"taohongMouldId\":\"abc\"}}}");
		when(bpmnReader.node(9L, "approve")).thenReturn(node);
		org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
			() -> service.resolveMouldId(doc(), 555L));
	}

	@Test
	@DisplayName("无实例上下文且无手选 → 回落流程级默认模板")
	void processDefaultWhenNoContext() {
		when(instanceMapper.selectById(1L)).thenReturn(null);
		WfOdocProcessSet set = new WfOdocProcessSet();
		set.setTaohongMouldId(999L);
		when(processSetMapper.selectOne(any())).thenReturn(set);
		assertEquals(Long.valueOf(999L), service.resolveMouldId(doc(), null));
	}
}
