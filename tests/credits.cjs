const { test } = require('node:test')
const assert = require('node:assert/strict')
const { loadCreditReport } = require('../dist/credits-tests/credits/audit.js')
const { parseGrades, parseStudent, selectPlan } = require('../dist/credits-tests/credits/plan.js')
const { parseEnrollment, finalFailures, yearRequirements } = require('../dist/credits-tests/credits/enrollment.js')

const profile = '<table><tr><td>学院</td><td>甲学院</td><td>专业</td><td>甲专业</td><td>年级</td><td>2024</td></tr></table>'
const directory = JSON.stringify({ data: [
  { yxm: '乙学院', zyInfo: [{ pid: 10, zym: '甲专业' }] },
  { yxm: '甲学院', zyInfo: [{ pid: 11, zym: '甲专业（实验班）' }, { pid: 12, zym: '甲专业(2024版2025修订)' }, { pid: 13, zym: '甲专业' }] },
] })
const catalog = '<h2>甲专业 专业培养方案</h2><b>3、毕业学分要求</b><br>必修2学分，选修5学分，总学分：7学分。'
const row = (...values) => '<tr>' + values.map(value => '<td>' + value + '</td>').join('') + '</tr>'
const pool = code => '<table>' + row('序号', '课程号', '课程名称') + row(1, code, '课程') + '</table>'

function grade(code, term, credits, point = 2, checked = true) {
  return '<tr><td>' + term + '</td><td>' + code + '</td><td>课名</td><td class="tj-xf">' + credits
    + '</td><td class="tj-cjjd">' + point + '</td><td><input class="choose" ' + (checked ? 'checked' : '') + '></td></tr>'
}
const grades = '<table id="bzyTable">' + row('学期', '课程编号', '课程名称', '学分', '绩点')
  + grade('A1000001', '20241', 2, 0) + grade('A1000001', '20242', 2) + grade('A1000001', '20251', 2)
  + grade('A1000002', '20241', 2, 3, false) + grade('A1000003', '20242', 2)
  + grade('A1000004', '20251', 1.5) + grade('A1000005', '20251', 3.5) + '</table>'

function moduleTable(name, code, required, elective, earned, note = '') {
  return '<h3>' + name + '</h3><table>'
    + row('课程号', '课程名称', '学分', '开课学期', '修读要求', '学期：成绩', '获得学分')
    + row(code, '课名', earned || 2, '1', required ? '必修★' : '选修', earned ? '20242:通过' : '', earned)
    + row('学分要求', '必修：' + required + ' 学分，选修：' + elective + ' 学分', '选修 : 20')
    + row('备注', note) + '</table>'
}
const comparison = '<h3>甲专业专业培养方案对照</h3><h3>1. 专业教育</h3>'
  + moduleTable('（1）专业基础课', 'A1000001', 4, 0, 2)
  + '<h3>（2）专业方向课</h3>'
  + moduleTable('（2.1）方向一', 'A1000003', 0, 2, 2, '方向课总和不低于2学分')
  + moduleTable('（2.选修）方向二', 'A1000003', 0, 2, 2, '方向课总和不低于2学分')
  + '<h3>（3）美育</h3><b>学分要求：</b>必修：0 学分，选修：2 学分<b>备注：</b>课程池'
  + '<h3>（4）个性化创新实践</h3>学分要求：必修：0 学分，选修：1 学分'
  + '<table>' + row('序号', '认定学期', '名称', '认定学分') + row(1, '20241', '项目', 2) + row('合计', 2) + '</table>'
  + '<h3>（5）劳动教育</h3>备注：32 学时<h3>未在培养方案中的课程</h3><table></table>'

function timetable(...selections) {
  return '2026-2027学年1学期 学生课表' + selections.map(([code, amount]) =>
    '<div class="kbTd">教学班<br>' + code + '-课程<br><span>必修 ' + amount + '学分</span></div>').join('')
    + '<table>' + row('教学班分类', '课程号-课程名', '教学班', '类别', '选课状态')
    + selections.map(([code, , status = '正常']) => row('理论', code + '-课程', '班', '必修', status)).join('') + '</table>'
}

function report(overrides = {}) {
  const pages = { profile, directory, grades, comparison, catalog, courses: timetable(), finals: '<table></table>', arts: pool('A1000004'), ...overrides }
  return loadCreditReport(async (key, id) => {
    if (key === 'catalog') assert.equal(id, 13)
    if (!pages[key]) throw new Error('页面不可用')
    return pages[key]
  })
}

test('按学院、专业、年级匹配，排除实验班与后续修订', () => {
  const student = parseStudent(profile)
  assert.equal(selectPlan(directory, student).id, 13)
  assert.equal(selectPlan(directory, { ...student, year: 2025 }).id, 12)
  assert.throws(() => selectPlan(directory, { ...student, year: 2023 }))
  assert.throws(() => selectPlan(directory, { ...student, college: '其他' }))
})

test('成绩按首次有效通过去重，排除未选中及不及格记录', () => {
  const { passed } = parseGrades(grades)
  assert.equal(passed.size, 4)
  assert.equal(passed.get('A1000001').term, '20242')
  assert.equal(passed.has('A1000002'), false)
})

test('合并方向额度，创新认定封顶，课程池单列估算，按课程号排除同名课程', async () => {
  const result = await report()
  assert.equal(result.mismatch, true)
  assert.equal(result.target.total, 7)
  assert.equal(result.quota.total, 9)
  assert.equal(result.details[1].name, '专业方向课')
  assert.equal(result.details[1].earned, 2)
  assert.equal(result.details[4].note, '32 学时')
  assert.equal(result.passed, 9)
  assert.equal(result.earned, 6.5)
  assert.equal(result.estimate, 1.5)
  assert.equal(result.innovation, 1)
  assert.deepEqual(result.pending.map(g => g.code), ['A1000005'])
  assert.deepEqual(result.history.map(h => h.cumulative), [1, 5, 6.5])
  assert.deepEqual(result.missing, { required: 2, elective: 0.5, total: 2.5 })
})

test('正文或课程池不可用时显示警告，不猜总分或课程归属', async () => {
  const partial = await report({ arts: '' })
  assert.equal(partial.estimate, 0)
  assert.equal(partial.warnings.length, 1)
  assert.equal(partial.pending.length, 2)
  const result = await report({ catalog: '服务不可用' })
  assert.equal(result.target, undefined)
  assert.equal(result.earned, 5)
  assert.equal(result.warnings.length, 1)
})

test('错专业、登录提示和学分格式错误均拒绝生成报告', async () => {
  await assert.rejects(report({ comparison: comparison.replace('甲专业', '乙专业') }), /专业不一致/)
  await assert.rejects(report({ grades: '请登录' }), /主修成绩总表/)
  await assert.rejects(report({ comparison: comparison.replace('必修：4', '必修：未知') }), /无法识别/)
})

test('统计标记、绩点列或认定明细缺失时不生成零学分结果', async () => {
  await assert.rejects(report({ grades: grades.replace('class="choose"', '') }), /学分统计标记/)
  await assert.rejects(report({ grades: grades.replace('tj-cjjd', '') }), /绩点列/)
  await assert.rejects(report({ comparison: comparison.replace(row('合计', 2), row('合计', 3)) }), /明细与合计/)
})

test('本学年缺课仅含本年应修完的必修，跨年课程归入最后一个学期', () => {
  const courses = ['1,4,5,7', '2', '4', '5', '6', 'S3', '7', '8', '每年', ''].map(offered =>
    ({ offered, credits: 1, earned: 0, kind: 'required' }))
  const module = { courses, note: '四年测试汇总合格获得相应学分' }
  const third = yearRequirements(module, 3, 9)
  assert.deepEqual(third.required.map(c => c.offered), ['5', '6', 'S3'])
  assert.equal(third.gap, 3)
  assert.deepEqual(yearRequirements(module, 4, 9).required.map(c => c.offered), ['1,4,5,7', '7', '8', '每年'])
  assert.equal(yearRequirements({ courses: courses.slice(0, 2) }, 3, 3).gap, 0)
})

test('课表保留正常选课，理论实验去重，不把零学分改为方案学分', () => {
  const courses = timetable(['A1000001', 3], ['A1000001', '.0'], ['A1000002', '.0'], ['A1000003', 4, '退选'])
  const { term, selected } = parseEnrollment(courses, '20261')
  assert.equal(term, '20261')
  assert.deepEqual(selected.map(s => s.credits), [3, 0])
  assert.throws(() => parseEnrollment(courses, '20252'))
})

const currentPlan = comparison.replace('<h3>未在培养方案中的课程', moduleTable('（6）本学年课程', 'A1000006', 2, 0, '')
  .replace('<td>1</td>', '<td>5</td>') + '<h3>未在培养方案中的课程')
const withResult = (...records) => grades.replace('</table>', records.join('') + '</table>')
const current = { comparison: currentPlan, courses: timetable(['A1000006', 2], ['A1000001', 2]) }

test('混合模块的待修和已修课程都先列选修，保留本学年必修缺口', async () => {
  const mixed = comparison.replace(row('学分要求', '必修：4 学分，选修：0 学分', '选修 : 20'),
    row('A1000006', '本年必修', 2, '5', '必修★', '', '')
    + row('A1000007', '已修选修', 1, '4', '选修', '20252:通过', 1)
    + row('A1000008', '待修选修', 1, '7', '选修', '', '')
    + row('学分要求', '必修：4 学分，选修：2 学分', '选修 : 20'))
  const { details: [item] } = await report({ comparison: mixed })
  assert.deepEqual(item.options.map(c => c.code), ['A1000008', 'A1000006'])
  assert.deepEqual(item.applied.map(a => a.course.code), ['A1000007', 'A1000001'])
  assert.deepEqual(item.visibleGap, { elective: 1, required: 2 })
  assert.equal(item.earned, 3)
})

test('未出分先算已修，旧挂科不阻止重修，本学期挂科即扣除，原来已通过的课不重计', async () => {
  const before = await report({ ...current, grades: withResult(grade('A1000006', '20252', 2, 0)) })
  assert.equal(before.studied, 11)
  assert.equal(before.earned, 8.5)
  assert.equal(before.failed, 0)
  assert.equal(before.details.at(-1).projected, 2)
  assert.equal(before.history.at(-1).projected, 2)
  assert.equal(before.details.at(-1).options.length, 0)
  assert.equal(before.history.at(-1).amount, 2)
  const after = await report({ ...current, grades: withResult(grade('A1000006', '20261', 2, 0, false)) })
  assert.equal(after.studied, 9)
  assert.equal(after.earned, 6.5)
  assert.equal(after.failed, 2)
  assert.equal(after.projected, 0)
  assert.equal(after.history.at(-1).failed, 2)
  assert.equal(after.details.at(-1).failed, 2)
  assert.equal(after.details.at(-1).options[0].failedTerm, '20261')
  assert.equal(after.details.at(-1).visibleGap.required, 2)
  assert.equal(after.details.at(-1).options[0].code, 'A1000006')
  const makeup = await report({ ...current, grades: withResult(grade('A1000006', '20261', 2, 0, false), grade('A1000006', '20261', 2, 1)) })
  assert.equal(makeup.studied, 11)
  assert.equal(makeup.earned, 8.5)
  assert.equal(makeup.projected, 0)
  assert.equal(makeup.failed, 0)
  assert.equal(makeup.history.at(-1).failed, 0)
})

test('期末按本学期总成绩或合并成绩判断，不因卷面分不及格扣除学分', async () => {
  const finals = '<table>' + row('学年学期', '课程编号', '期末考核成绩', '总成绩', '带随课实验合并成绩')
    + row('20252', 'A1000001', 0, 0, '') + row('20261', 'A1000002', 45, 65, '')
    + row('20261', 'A1000003', 51, 45, 67) + row('20261', 'A1000006', 65, 61, '不及格') + '</table>'
  assert.deepEqual([...finalFailures(finals, '20261')], ['A1000006'])
  const result = await report({ ...current, finals })
  assert.equal(result.studied, 9)
  assert.equal(result.earned, 6.5)
  assert.equal(result.failed, 2)
  assert.equal(result.history.at(-1).failed, 2)
})

test('同课多次挂科只标一次，挂科不占学分，课程池红段不超过选修缺口', async () => {
  const result = await report({
    comparison: currentPlan,
    grades: withResult(grade('A1000006', '20251', 2, 0), grade('A1000006', '20252', 2, 0), grade('A1000007', '20252', 2, 0)),
    arts: pool('A1000004').replace('</table>', row(2, 'A1000007', '课程') + '</table>'),
  })
  assert.equal(result.earned, 6.5)
  assert.equal(result.studied, 9)
  assert.equal(result.failed, 2.5)
  assert.equal(result.details.at(-1).failed, 2)
  assert.equal(result.details.find(m => m.name === '美育').failed, 0.5)
  assert.equal(result.history.at(-1).term, '20252')
  assert.equal(result.history.at(-1).amount, 0)
  assert.equal(result.history.at(-1).failed, 2.5)
  assert.equal(result.history.at(-1).cumulative, 6.5)
})

test('课程池封顶不影响已修总数，未归类选课仅计入已修', async () => {
  const result = await report({ courses: timetable(['A1000007', 2], ['A1000008', 1]), arts: pool('A1000004')
    .replace('</table>', row(2, 'A1000007', '课程') + '</table>') })
  assert.equal(result.studied, 12)
  assert.equal(result.projected, 0.5)
  assert.equal(result.earned, 7)
  assert.equal(result.pending.at(-1).code, 'A1000008')
})
