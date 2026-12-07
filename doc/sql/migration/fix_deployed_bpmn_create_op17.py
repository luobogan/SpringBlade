#!/usr/bin/env python3
"""
修复「已部署 BPMN 工件」中创建节点(nodeType=0)的 opType=17 → 4（所有人）。

背景：blade-workflow 配置 operator-from-bpmn=true + wf-table-retirement=true，
运行期操作者只读已部署 BPMN（ACT_GE_BYTEARRAY），不读 wf_node_operator 表。
之前只改了草稿 bpmn_xml + 表，已部署工件仍是 17 → 发起页过滤把所有人排除。

严格限定：wf:node nodeType="0" 块内的 wf:operator opType="17"。
审批节点的 17（退回发起人语义）绝不改。

用法：python fix_deployed_bpmn_create_op17.py [--apply]   （默认 dry-run）
"""
import sys
import re
import pymysql

APPLY = '--apply' in sys.argv
CONF = dict(host='127.0.0.1', user='root', password='123456', database='blade', charset='utf8mb4')

conn = pymysql.connect(**CONF, autocommit=False)
cur = conn.cursor()
cur.execute("SELECT id, name, proc_def_id FROM wf_process_definition WHERE status=1 AND is_deleted=0 ORDER BY name")
defs = cur.fetchall()
print(f'已发布流程: {len(defs)}')

changed = []
for def_id, name, proc_def_id in defs:
    if not proc_def_id:
        continue
    # proc_def_id 格式 key:version:dbid，整个字符串就是 ACT_RE_PROCDEF.ID_
    pd_id = str(proc_def_id)
    # Flowable 8: ACT_RE_PROCDEF 无 BYTEARRAY_ID_，用 RESOURCE_NAME_ + DEPLOYMENT_ID_ 定位 ACT_GE_BYTEARRAY
    cur.execute("SELECT RESOURCE_NAME_, DEPLOYMENT_ID_ FROM ACT_RE_PROCDEF WHERE ID_=%s", (pd_id,))
    r = cur.fetchone()
    if not r:
        print(f'  {name}: 未找到procdef {pd_id}')
        continue
    res_name, deployment_id = r
    cur.execute("SELECT ID_, BYTES_ FROM ACT_GE_BYTEARRAY WHERE NAME_=%s AND DEPLOYMENT_ID_=%s", (res_name, deployment_id))
    rb = cur.fetchone()
    if not rb or not rb[1]:
        continue
    bytearray_id, raw = rb
    xml = raw.decode('utf-8') if isinstance(raw, bytes) else str(raw)

    # 只替换 nodeType="0" 的 wf:node 块内第一个 opType="17" 的 wf:operator
    pat = re.compile(r'(<wf:node\s[^>]*nodeType="0"[^>]*>\s*<wf:operator\s[^>]*opType=")17(")', re.S)
    new_xml, n = pat.subn(r'\g<1>4\g<2>', xml, count=1)
    if n > 0:
        changed.append((def_id, name, bytearray_id, xml))
        if APPLY:
            cur.execute("UPDATE ACT_GE_BYTEARRAY SET BYTES_=%s WHERE ID_=%s", (new_xml.encode('utf-8'), bytearray_id))

print(f'需改已部署BPMN: {len(changed)} 个')
for _, name, bid, _ in changed:
    print(' ', name, 'bytearray=', bid)

if not APPLY:
    print('DRY-RUN，未写库。加 --apply 执行。')
    conn.rollback()
else:
    conn.commit()
    print('已提交。')
conn.close()
