# -*- coding: utf-8 -*-
"""退税管理 P0/P1 演示数据与端到端验证脚本"""
import json, sys
from urllib.request import Request, urlopen
from urllib.parse import urlencode
from urllib.error import HTTPError

BASE = 'http://127.0.0.1:48080/admin-api'

def login():
    req = Request(BASE + '/system/auth/login', data=json.dumps({'username': 'admin', 'password': 'admin123'}).encode(),
                  headers={'Content-Type': 'application/json', 'tenant-id': '1'}, method='POST')
    r = json.loads(urlopen(req, timeout=30).read())
    return r['data']['accessToken']

TOKEN = login()
HEADERS = {'Content-Type': 'application/json', 'tenant-id': '1', 'Authorization': 'Bearer ' + TOKEN}

def call(method, path, data=None, params=None):
    url = BASE + path
    if params:
        url += '?' + urlencode(params)
    body = json.dumps(data).encode() if data is not None else None
    req = Request(url, data=body, headers=HEADERS, method=method)
    try:
        return json.loads(urlopen(req, timeout=120).read())
    except HTTPError as e:
        try:
            return json.loads(e.read())
        except Exception:
            return {'code': e.code, 'msg': str(e)}

def ok(resp, label):
    if resp.get('code') != 0:
        print('[FAIL]', label, '=>', resp.get('code'), resp.get('msg'))
        return False
    return True

def data(resp, label):
    if not ok(resp, label):
        print(json.dumps(resp, ensure_ascii=False)[:300])
        sys.exit(1)
    return resp.get('data')

print('== 0. 清理旧演示数据')
old = data(call('GET', '/tax-refund/data/declaration/list', params={'pageSize': 500}), 'list decl')
for d in old:
    if d['declarationNo'] in ('010120260001', '010120260002', '010120260003', '010120260004'):
        call('DELETE', '/tax-refund/data/declaration/delete', params={'id': d['id']})
for b in data(call('GET', '/tax-refund/data/refundBatch/list', params={'pageSize': 500}), 'list batch'):
    call('DELETE', '/tax-refund/data/refundBatch/delete', params={'id': b['id']})

print('== 1. 创建演示报关单')
decls = {}
payloads = [
    dict(declarationNo='010120260001', contractNo='SC-2026-001', piNo='PI-2026-001', customerName='ACME TRADING INC',
         salesperson='张三', country='美国', supervisionMode='0110', tradeMode='FOB', agentFlag=False,
         goodsName='智能扫地机器人', quantity=200, unit='台', amount=38000, currency='USD', estimatedRefundAmount=26000,
         contractDate='2026-12-22', factoryInvoiceDate='2026-12-22', exportDate='2026-12-25', releaseDate='2026-12-23',
         vesselDate='2026-12-24', blNo='BL20261224001', receiptDate='2026-12-25', remark='演示：齐套可申报'),
    dict(declarationNo='010120260002', contractNo='SC-2026-002', piNo='PI-2026-002', customerName='EURO HOME GMBH',
         salesperson='李四', country='德国', supervisionMode='0110', tradeMode='CIF', agentFlag=False,
         goodsName='便携榨汁机', quantity=500, unit='台', amount=27000, currency='EUR', estimatedRefundAmount=18000,
         contractDate='2026-11-10', factoryInvoiceDate='2026-11-12', exportDate='2026-12-02', releaseDate='2026-11-30',
         vesselDate='2026-12-01', blNo='BL20261130002', remark='演示：部分资料缺料、逾期'),
    dict(declarationNo='010120260003', contractNo='SC-2026-003', piNo='PI-2026-003', customerName='SAKURA TRADING',
         salesperson='王五', country='日本', supervisionMode='0110', tradeMode='FOB', agentFlag=True,
         goodsName='户外露营灯', quantity=800, unit='件', amount=16000, currency='USD', estimatedRefundAmount=11000,
         contractDate='2026-12-18', factoryInvoiceDate='2026-12-18', exportDate='2026-12-24', releaseDate='2026-12-21',
         vesselDate='2026-12-23', blNo='BL20261223003', eportAgentCertNo='YD-2026-003', remark='演示：一达通代理，需代理证'),
    dict(declarationNo='010120260004', contractNo='SC-2026-004', piNo='PI-2026-004', customerName='GLOBAL PARTS LTD',
         salesperson='赵六', country='英国', supervisionMode='0110', tradeMode='FOB', agentFlag=False,
         goodsName='汽车配件', quantity=300, unit='套', amount=12000, currency='USD', estimatedRefundAmount=8000,
         contractDate='2026-12-24', remark='演示：刚录入，尚未生成清单')
]
for p in payloads:
    d = data(call('POST', '/tax-refund/data/declaration/create', p), 'create ' + p['declarationNo'])
    decls[p['declarationNo']] = d
    print('  created', p['declarationNo'], 'id=', d['id'], 'kit=', d['kitStatus'])

A = decls['010120260001']
B = decls['010120260002']
C = decls['010120260003']
D = decls['010120260004']

print('== 2. 生成清单（A/B/C）')
for name, d in (('A', A), ('B', B), ('C', C)):
    r = data(call('POST', '/tax-refund/checklist/generate', {'declarationId': d['id']}), 'generate ' + name)
    print('  ', name, d['declarationNo'], 'generated=', r.get('generated'), 'summary=', r.get('summary'))

items_c = data(call('GET', '/tax-refund/data/checklistItem/list', params={'declarationIdEq': C['id'], 'pageSize': 100}), 'items C')
agent_items = [i for i in items_c if '代理证' in i['itemName']]
print('  C 条件必填项（agentFlag=true 生成）：', [i['itemName'] for i in agent_items])

print('== 3. A 提交全部必填（非归档）清单项')
items_a = data(call('GET', '/tax-refund/data/checklistItem/list', params={'declarationIdEq': A['id'], 'pageSize': 100}), 'items A')
good_name = '010120260001-张三-美国-ACME TRADING INC-20261225.pdf'
for it in items_a:
    if it['docCategory'] != 'ARCHIVE' and it['requiredType'] != 'OPTIONAL':
        r = data(call('POST', '/tax-refund/checklist/submit', {
            'id': it['id'], 'docNo': 'DOC-' + it['itemCode'], 'fileName': good_name,
            'fileUrl': '/shared/taxrefund/010120260001/' + good_name, 'operator': '张三'
        }), 'submit A ' + it['itemCode'])
        print('   submit', it['itemCode'], it['itemName'], '=> delay', r.get('delayDays'), 'nameOk', r.get('nameRuleOk'), '|', r.get('summary'))
kit_a = data(call('POST', '/tax-refund/kit/check', {'declarationId': A['id']}), 'checkKit A')
print('  A 齐套校验：ready=', kit_a['ready'], '|', kit_a['summary'])

print('== 4. A 装运确认（一致）')
r = data(call('POST', '/tax-refund/shipment/save-and-verify', {
    'declarationId': A['id'], 'orderNo': 'PO-2026-001', 'containerNo': 'CSNU1234567', 'sealNo': 'SL889900',
    'loadingDate': '2026-12-22', 'loadingPhotos': '/shared/loading/010120260001-1.jpg,/shared/loading/010120260001-2.jpg',
    'loadingListUrl': '/shared/loading/010120260001-list.xlsx', 'actualQty': 200, 'actualAmount': 38000,
    'currency': 'USD', 'goodsName': '智能扫地机器人', 'consignee': 'ACME TRADING INC', 'confirmedBy': '张三'
}), 'ship A')
print('  A shipment:', r['compareStatus'], '|', r['diffDetail'])

print('== 5. B 装运确认（不一致）')
r = data(call('POST', '/tax-refund/shipment/save-and-verify', {
    'declarationId': B['id'], 'orderNo': 'PO-2026-002', 'containerNo': 'TGHU7654321', 'sealNo': 'SL112233',
    'loadingDate': '2026-11-28', 'loadingPhotos': '', 'loadingListUrl': '', 'actualQty': 480, 'actualAmount': 27000,
    'currency': 'EUR', 'goodsName': '便携果汁机', 'consignee': 'EURO HOME GMBH', 'confirmedBy': '李四'
}), 'ship B')
print('  B shipment:', r['compareStatus'], '|', r['diffDetail'])

print('== 6. A 费用发票（合规）')
inv_a1 = data(call('POST', '/tax-refund/data/expense/create', {
    'declarationId': A['id'], 'declarationNo': A['declarationNo'], 'expenseType': 'INLAND_TRUCK',
    'settlementType': 'SINGLE', 'supplierName': '顺达拖车运输有限公司', 'invoiceNo': '044002600111',
    'invoiceType': 'SPECIAL', 'taxRate': 9, 'taxFree': False, 'amount': 1200,
    'remarks': '报关单号 010120260001；运输工具 粤B12345；起运地 深圳盐田；目的地 深圳蛇口港；运输物品 智能扫地机器人',
    'payVoucherNo': 'PAY-20261223-01', 'payDate': '2026-12-23'
}), 'create inv A1')
print('  ', data(call('POST', '/tax-refund/expense/check', {'id': inv_a1['id']}), 'check A1')['checkResult'])
inv_a2 = data(call('POST', '/tax-refund/data/expense/create', {
    'declarationId': A['id'], 'declarationNo': A['declarationNo'], 'expenseType': 'INTL_FREIGHT',
    'settlementType': 'MONTHLY', 'statementNo': 'ST-2026-12', 'supplierName': '环球国际货代有限公司', 'invoiceNo': '044002600222',
    'invoiceType': 'TAX_FREE_AGENT', 'taxFree': True, 'amount': 5000, 'intlAmount': 4200, 'domesticAmount': 800,
    'splitFlag': True, 'remarks': '报关单号 010120260001；提运单号 BL20261224001；国际段 4200 元，国内段港杂 800 元'
}), 'create inv A2')
r2 = data(call('POST', '/tax-refund/expense/check', {'id': inv_a2['id']}), 'check A2')
print('  ', r2['checkResult'], '| issues=', r2['issues'])

print('== 7. B 费用发票（不合规示例）')
inv_b = data(call('POST', '/tax-refund/data/expense/create', {
    'declarationId': B['id'], 'declarationNo': B['declarationNo'], 'expenseType': 'INTL_FREIGHT',
    'settlementType': 'SINGLE', 'supplierName': '环球国际货代有限公司', 'invoiceNo': '044002600333',
    'invoiceType': 'TAX_FREE_AGENT', 'taxFree': True, 'amount': 3000, 'remarks': '国际段运费 3000 元'
}), 'create inv B')
rb = data(call('POST', '/tax-refund/expense/check', {'id': inv_b['id']}), 'check B')
print('  ', rb['checkResult'])
print('   issues=', rb['issues'])

print('== 8. B 逾期提交一项 + 扫描逾期')
items_b = data(call('GET', '/tax-refund/data/checklistItem/list', params={'declarationIdEq': B['id'], 'pageSize': 100}), 'items B')
first_b = [i for i in items_b if i['itemCode'] == 'N1-01'][0]
r = data(call('POST', '/tax-refund/checklist/submit', {
    'id': first_b['id'], 'docNo': 'SC-2026-002', 'fileName': '010120260002-李四-德国-EURO HOME GMBH-20261225.pdf',
    'operator': '李四'
}), 'submit B N1-01')
print('  B N1-01 逾期提交：delayDays=', r.get('delayDays'), 'summary=', r.get('summary'))
scan = data(call('POST', '/tax-refund/sla/scan', {}), 'scanSla')
print('  scanSla:', scan)
kit_b = data(call('POST', '/tax-refund/kit/check', {'declarationId': B['id']}), 'checkKit B')
print('  B 齐套：ready=', kit_b['ready'], '|', kit_b['summary'])
kit_c = data(call('POST', '/tax-refund/kit/check', {'declarationId': C['id']}), 'checkKit C')
print('  C 齐套：ready=', kit_c['ready'], '|', kit_c['summary'])

print('== 9. 退税申报：B 被阻断，A 通过')
reject = call('POST', '/tax-refund/refund/submit', {'declarationIds': [B['id']], 'batchMonth': '2026-12'})
print('  B 申报（预期被拒）：code=', reject.get('code'), 'msg=', reject.get('msg'))
ra = data(call('POST', '/tax-refund/refund/submit', {'declarationIds': [A['id']], 'batchMonth': '2026-12', 'remark': '演示申报批次'}), 'refund A')
print('  A 申报成功：batch=', ra['batch']['batchNo'], 'count=', ra['declarationCount'], 'refund=', ra['batch']['totalRefundAmount'],
      'archiveItemsRefreshed=', ra['archiveItemsRefreshed'])

print('== 10. A 一票一档：建档 → 命名不合规拦截 → 修正后归档')
res = data(call('POST', '/tax-refund/archive/create', {'declarationId': A['id']}), 'archive create A')
archive_id = res['archiveId']
print('  archiveId=', archive_id, 'archiveNo=', res['archiveNo'], 'archived=', res['archived'], 'issues=', res['issues'])
good_file = '010120260001-张三-美国-ACME TRADING INC-20261225.pdf'
r = data(call('POST', '/tax-refund/archive/save-file', {
    'archiveId': archive_id, 'fileType': '报关单', 'fileName': good_file,
    'fileUrl': '/shared/archive/010120260001/' + good_file, 'storageMode': 'PRIMARY'
}), 'save primary')
print('  +PRIMARY nameRuleOk=', r.get('nameRuleOk'), 'issues=', r['issues'])
r = data(call('POST', '/tax-refund/archive/save-file', {
    'archiveId': archive_id, 'fileType': '报关单', 'fileName': good_file,
    'fileUrl': '/mnt/backup/010120260001/' + good_file, 'storageMode': 'BACKUP'
}), 'save backup')
print('  +BACKUP nameRuleOk=', r.get('nameRuleOk'), 'issues=', r['issues'])
r = data(call('POST', '/tax-refund/archive/save-file', {
    'archiveId': archive_id, 'fileType': '报关单', 'fileName': '报关单扫描件.pdf',
    'fileUrl': '/paper/010120260001/扫描件.pdf', 'storageMode': 'PAPER', 'physicalLocation': 'A柜-03盒'
}), 'save paper bad')
print('  +PAPER(不合规命名) nameRuleOk=', r.get('nameRuleOk'), 'archived=', r['archived'], 'issues=', r['issues'])
bad_file = [f for f in r['files'] if f['fileName'] == '报关单扫描件.pdf'][0]
call('DELETE', '/tax-refund/data/archiveFile/delete', params={'id': bad_file['id']})
r = data(call('POST', '/tax-refund/archive/save-file', {
    'archiveId': archive_id, 'fileType': '报关单', 'fileName': good_file,
    'fileUrl': '/paper/010120260001/' + good_file, 'storageMode': 'PAPER', 'physicalLocation': 'A柜-03盒'
}), 'save paper good')
print('  +PAPER(合规命名) nameRuleOk=', r.get('nameRuleOk'), 'archived=', r['archived'], 'issues=', r['issues'],
      'retentionEndDate=', r['pack'].get('retentionEndDate'))

print('== 11. 总览')
ov = data(call('GET', '/tax-refund/overview'), 'overview')
keys = ['declarationTotal', 'kitReady', 'kitBlocked', 'kitWaiting', 'kitRate', 'itemTotal', 'itemPending', 'itemOverdue',
        'breachTotal', 'breachPending', 'expenseBad', 'shipmentBad', 'archiveDone', 'archivePending']
print('  ', {k: ov.get(k) for k in keys})
print('  deptStats=', ov.get('deptStats'))
print('  overdueItems=', [(x['declarationNo'], x['itemName'], x['delayDays']) for x in ov.get('overdueItems', [])][:6])
print('ALL DONE')
