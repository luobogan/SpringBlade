import pymysql,re,json,shutil
c=pymysql.connect(host='127.0.0.1',user='root',password='123456',database='blade',charset='utf8mb4',autocommit=True)
cur=c.cursor()
cur.execute("SELECT bpmn_xml FROM wf_process_definition WHERE id=107")
xml=cur.fetchone()[0]

MENUS = ['submit','save','reject','forward','forwardRetract','transfer','deliver','sign','circulate','circulateFb','circulateNoFb','consult','consultFb','consultNoFb','consultReply','consultRetract','consultTransfer','opinion','attach','print','printLog','urge','timeoutSet','flowSet','submitToReject','read','withdraw','stop','custom']
LABELS = {'submit':'提交','save':'保存','reject':'退回','forward':'转发','forwardRetract':'转发收回','transfer':'转办','deliver':'转交','sign':'加签','circulate':'传阅','circulateFb':'传阅（需反馈）','circulateNoFb':'传阅（不需反馈）','consult':'意见征询','consultFb':'意见征询（需反馈）','consultNoFb':'意见征询（不需反馈）','consultReply':'征询回复','consultRetract':'征询收回','consultTransfer':'征询转办','opinion':'填写意见','attach':'附件','print':'打印','printLog':'打印日志','urge':'催办','timeoutSet':'超时设置','flowSet':'流转设定','submitToReject':'提交至退回节点','read':'查看','withdraw':'撤回','stop':'终止','custom':'自定义操作'}
DEFAULT = ['submit','save','reject','forward']

def add_menu(m):
    raw=m.group(1).strip()
    wrapped=False
    if raw.startswith('<![CDATA['):
        raw=raw[9:-3]; wrapped=True
    try:
        d=json.loads(raw)
    except: return m.group(0)
    st=d.setdefault('settings',{})
    if 'operateMenu' in st:
        return m.group(0)  # 已有配置，不动
    items=[{'key':k,'name':LABELS[k],'enabled':k in DEFAULT} for k in MENUS]
    st['operateMenu']={'items':items,'menus':DEFAULT}
    out=json.dumps(d,ensure_ascii=False,separators=(',',':'))
    return '<wf:extJson>'+('<![CDATA['+out+']]>' if wrapped else out)+'</wf:extJson>'

new_xml,n=re.subn(r'<wf:extJson>(.*?)</wf:extJson>',add_menu,xml,flags=re.S)
print('替换extJson块数=',n)
if n!=14:
    print('数量不符，放弃'); raise SystemExit(1)
cur.execute("UPDATE wf_process_definition SET bpmn_xml=%s WHERE id=107",(new_xml,))
cur.execute("SELECT LENGTH(bpmn_xml),draft_revision FROM wf_process_definition WHERE id=107")
print('更新后=',cur.fetchone())
c.close()
