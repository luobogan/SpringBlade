#!/usr/bin/env python3
"""
修复已发布流程「创建节点(nodeType=0)」的操作者配置：
  - opType=17（创建人本人，属配置错误）→ opType=4（所有人）
  - 有创建节点但无操作者 → 补一条 opType=4
同步改 wf_node_operator 表 + wf_process_definition.bpmn_xml（草稿）。

严格限定 node_type=0：审批节点的 opType=17（退回发起人语义）绝不改。
幂等：重复执行不产生重复数据。

用法：python fix_create_node_operator_op17.py [--apply]   （默认 dry-run）
"""
import sys
import re
import pymysql

APPLY = '--apply' in sys.argv
CONF = dict(host='127.0.0.1', user='root', password='123456', database='blade', charset='utf8mb4')

conn = pymysql.connect(**CONF, autocommit=False)
cur = conn.cursor()

# 1) 已发布且未删除、创建节点为 nodeType=0 的流程
cur.execute("""
    SELECT d.id, d.name, n.id AS node_id, n.node_key
    FROM wf_process_definition d
    JOIN wf_process_node n ON n.def_id = d.id AND n.node_type = 0
    WHERE d.status = 1 AND d.is_deleted = 0
    ORDER BY d.name
""")
rows = cur.fetchall()
print(f'已发布且有创建节点的流程: {len(rows)}')

changed_ops = 0
added_ops = 0
changed_bpmn = 0
backup_ops = []
backup_bpmn = []

for def_id, name, node_id, node_key in rows:
    cur.execute("SELECT id, op_type, obj_id FROM wf_node_operator WHERE node_id=%s AND is_deleted=0", (node_id,))
    ops = cur.fetchall()
    valid = [o for o in ops if o[1] in (3, 1, 2, 58, 4)]
    bad17 = [o for o in ops if o[1] == 17]

    # A) 把 17 改成 4（仅创建节点）
    for oid, otype, obj in bad17:
        backup_ops.append((oid, otype, obj))
        if APPLY:
            cur.execute("UPDATE wf_node_operator SET op_type=4, obj_id='', update_time=NOW() WHERE id=%s", (oid,))
        changed_ops += 1

    # B) 无任何合法操作者（原本为空或全是 17）→ 补一条 opType=4
    if not valid and not bad17:
        # 用雪花 ID 生成新主键（简单：max(id)+递增，用时间戳确保唯一）
        new_id = int(pymysql.converters.escape_item(str(def_id), pymysql.escape_char)) if False else None
        # 采用 SELECT MAX(id)+1（dev 库，并发低）
        cur.execute("SELECT COALESCE(MAX(id),0)+1 FROM wf_node_operator")
        new_id = cur.fetchone()[0]
        if APPLY:
            cur.execute("""INSERT INTO wf_node_operator
                (id, node_id, group_no, op_type, obj_id, bhxj, sign_order, batch_no, tenant_id, create_time, update_time, status, is_deleted)
                VALUES (%s,%s,1,4,'',0,0,0,'000000',NOW(),NOW(),1,0)""", (new_id, node_id))
        backup_ops.append((new_id, 'INSERT', node_id))
        added_ops += 1

    # C) 同步 BPMN 草稿 XML：只改该流程创建节点 wf:node nodeType=0 内的 opType=17 → 4
    cur.execute("SELECT bpmn_xml FROM wf_process_definition WHERE id=%s", (def_id,))
    r = cur.fetchone()
    xml = r[0] if r else None
    if xml:
        # 精确定位 nodeType="0" 的 wf:node 块，只替换其中第一个 wf:operator 的 opType
        pat = re.compile(r'(<wf:node\s[^>]*nodeType="0"[^>]*>\s*<wf:operator\s[^>]*opType=")17(")', re.S)
        new_xml, n = pat.subn(r'\g<1>4\g<2>', xml, count=1)
        if n > 0:
            backup_bpmn.append((def_id, name))
            if APPLY:
                cur.execute("UPDATE wf_process_definition SET bpmn_xml=%s WHERE id=%s", (new_xml, def_id))
            changed_bpmn += 1

print(f'需改 opType17→4: {changed_ops} 行')
print(f'需补 opType4: {added_ops} 行')
print(f'需改 BPMN: {changed_bpmn} 个流程')
if not APPLY:
    print('DRY-RUN，未写库。加 --apply 执行。')
    conn.rollback()
else:
    conn.commit()
    print('已提交。受影响的 op 记录备份（前 20）:', backup_ops[:20])
    print('受影响 BPMN 流程:', backup_bpmn)
conn.close()
