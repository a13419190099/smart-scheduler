<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'

const days = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']
const slots = Array.from({ length: 12 }, (_, i) => i + 1)

const terms = ref([])
const teachers = ref([])
const classrooms = ref([])
const courses = ref([])
const termId = ref(null)
const filterTeacher = ref(null)
const filterClassroom = ref(null)
const schedules = ref([])
const loading = ref(false)

// 预览相关
const preview = ref(null)
const previewMode = ref(false)
const generating = ref(false)

// 微调弹窗
const editVisible = ref(false)
const editForm = ref({})
const editLoading = ref(false)

const filteredSchedules = computed(() => {
  let list = schedules.value
  if (filterTeacher.value) list = list.filter(s => s.teacherId === filterTeacher.value)
  if (filterClassroom.value) list = list.filter(s => s.classroomId === filterClassroom.value)
  return list
})

// 按 (day, slot) 建立索引：一个格子可能有多条（不同周次），取第一条展示，其余计数
const gridMap = computed(() => {
  const map = new Map()
  for (const s of filteredSchedules.value) {
    for (let slot = s.startSlot; slot <= s.endSlot; slot++) {
      const key = `${s.weekDay}-${slot}`
      if (!map.has(key)) map.set(key, [])
      map.get(key).push(s)
    }
  }
  return map
})

async function loadBaseData() {
  try {
    const [t, tc, cr, co] = await Promise.all([
      http.get('/api/terms?size=100'),
      http.get('/api/teachers?size=100'),
      http.get('/api/classrooms?size=100'),
      http.get('/api/courses?size=100')
    ])
    terms.value = t.records || []
    teachers.value = tc.records || []
    classrooms.value = cr.records || []
    courses.value = co.records || []
    if (!termId.value && terms.value.length) termId.value = terms.value[0].id
  } catch (e) { /* 拦截器已提示 */ }
}

async function loadSchedules() {
  if (!termId.value) return
  loading.value = true
  try {
    let url = `/api/schedules?termId=${termId.value}&size=500`
    if (filterTeacher.value) url += `&teacherId=${filterTeacher.value}`
    if (filterClassroom.value) url += `&classroomId=${filterClassroom.value}`
    const data = await http.get(url)
    schedules.value = Array.isArray(data) ? data : (data.records || [])
  } catch (e) {} finally { loading.value = false }
}

async function generate() {
  if (!termId.value) return ElMessage.warning('请先选择学期')
  generating.value = true
  try {
    const data = await http.post('/api/schedules/generate', { termId: termId.value, slotsPerDay: 12 })
    preview.value = data
    previewMode.value = true
    if (data.success) {
      ElMessage.success(`排课完成：落位 ${data.draft.length} 条，搜索 ${data.nodes} 节点`)
    } else {
      ElMessage.warning(`未完全排课：${data.unplaced.length} 个课次未落位`)
    }
  } catch (e) {} finally { generating.value = false }
}

async function confirm() {
  if (!preview.value) return
  try {
    await ElMessageBox.confirm(
      `确认将 ${preview.value.draft.length} 条排课写入正式课表？写入后需微调才能改动。`,
      '确认落库', { type: 'warning' })
  } catch { return }
  try {
    await http.post('/api/schedules/confirm', { previewId: preview.value.previewId })
    ElMessage.success('确认成功，课表已落库')
    previewMode.value = false
    preview.value = null
    await loadSchedules()
  } catch (e) {}
}

function cancelPreview() {
  previewMode.value = false
  preview.value = null
}

function openEdit(s) {
  editForm.value = {
    id: s.id, teacherId: s.teacherId, classroomId: s.classroomId,
    weekDay: s.weekDay, startSlot: s.startSlot, endSlot: s.endSlot,
    weekStart: s.weekStart, weekEnd: s.weekEnd, version: s.version
  }
  editVisible.value = true
}

async function saveEdit() {
  editLoading.value = true
  try {
    const { id, ...body } = editForm.value
    await http.put(`/api/schedules/${id}`, body)
    ElMessage.success('微调成功')
    editVisible.value = false
    await loadSchedules()
  } catch (e) {} finally { editLoading.value = false }
}

async function removeSchedule(s) {
  try {
    await ElMessageBox.confirm(`确认取消 ${s.courseName}（周${days[s.weekDay - 1]} 第${s.startSlot}-${s.endSlot}节）？`, '取消排课', { type: 'warning' })
  } catch { return }
  try {
    await http.delete(`/api/schedules/${s.id}`)
    ElMessage.success('已取消')
    await loadSchedules()
  } catch (e) {}

}

function teacherName(id) { return teachers.value.find(t => t.id === id)?.name || '-' }
function roomNo(id) { return classrooms.value.find(c => c.id === id)?.roomNo || '-' }
function courseName(id) { return courses.value.find(c => c.id === id)?.courseName || '-' }

onMounted(async () => {
  await loadBaseData()
  await loadSchedules()
})
</script>

<template>
  <div class="page-container">
    <div class="page-header">
      <h2>课表管理</h2>
      <div class="toolbar" style="margin: 0">
        <el-select v-model="termId" placeholder="选择学期" style="width: 220px" @change="loadSchedules">
          <el-option v-for="t in terms" :key="t.id" :label="t.name" :value="t.id" />
        </el-select>
        <el-button type="primary" :loading="generating" @click="generate">生成课表</el-button>
        <el-button v-if="previewMode" type="success" @click="confirm">确认落库</el-button>
        <el-button v-if="previewMode" @click="cancelPreview">放弃预览</el-button>
      </div>
    </div>

    <div class="card" style="margin-bottom: 16px">
      <div class="toolbar">
        <span>筛选：</span>
        <el-select v-model="filterTeacher" placeholder="全部教师" clearable style="width: 180px" @change="loadSchedules">
          <el-option v-for="t in teachers" :key="t.id" :label="t.name" :value="t.id" />
        </el-select>
        <el-select v-model="filterClassroom" placeholder="全部教室" clearable style="width: 180px" @change="loadSchedules">
          <el-option v-for="c in classrooms" :key="c.id" :label="c.roomNo" :value="c.id" />
        </el-select>
        <el-tag v-if="previewMode" type="warning">预览模式（未落库）</el-tag>
        <el-tag v-else type="success">正式课表</el-tag>
      </div>
    </div>

    <!-- 预览：未落位课程与原因 -->
    <div class="card" v-if="previewMode && preview" style="margin-bottom: 16px">
      <h3 style="margin-top: 0">排课报告</h3>
      <p>状态：{{ preview.success ? '全部落位' : '部分未落位' }} ｜ 落位 {{ preview.draft.length }} 条 ｜
         搜索节点 {{ preview.nodes }} ｜ {{ preview.exhausted ? '已穷举证明无解' : (preview.budgetExceeded ? '预算超限' : '正常结束') }}</p>
      <el-table v-if="preview.unplaced.length" :data="preview.unplaced" size="small" border>
        <el-table-column prop="courseName" label="未落位课程" />
        <el-table-column prop="length" label="课次节数" width="100" />
        <el-table-column label="被拒原因">
          <template #default="{ row }">
            <el-tag v-for="(count, reason) in row.reasons" :key="reason" size="small" style="margin-right:6px">
              {{ reason }}: {{ count }}
            </el-tag>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- 课表网格 -->
    <div class="card" v-loading="loading">
      <div style="overflow-x: auto">
        <div class="schedule-grid">
          <div class="grid-cell header">节次</div>
          <div class="grid-cell header" v-for="d in days" :key="d">{{ d }}</div>
          <template v-for="slot in slots" :key="slot">
            <div class="grid-cell slot-label">第{{ slot }}节</div>
            <div v-for="day in 7" :key="day" class="grid-cell"
                 :class="{ 'has-course': gridMap.get(`${day}-${slot}`)?.length && !previewMode,
                           'preview': gridMap.get(`${day}-${slot}`)?.length && previewMode }"
                 @click="gridMap.get(`${day}-${slot}`)?.[0] && !previewMode && openEdit(gridMap.get(`${day}-${slot}`)[0])">
              <template v-if="gridMap.get(`${day}-${slot}`)?.length">
                <div class="course-chip" v-for="(s, i) in gridMap.get(`${day}-${slot}`).slice(0, 2)" :key="s.id || i">
                  <div class="name">{{ s.courseName || courseName(s.courseId) }}</div>
                  <div class="meta">{{ s.teacherName || teacherName(s.teacherId) }} · {{ s.roomNo || roomNo(s.classroomId) }}</div>
                  <div class="meta" v-if="s.weekStart > 1 || s.weekEnd < 16">周{{ s.weekStart }}-{{ s.weekEnd }}</div>
                </div>
                <div v-if="gridMap.get(`${day}-${slot}`).length > 2" class="meta">
                  +{{ gridMap.get(`${day}-${slot}`).length - 2 }} 更多
                </div>
              </template>
            </div>
          </template>
        </div>
      </div>
      <p style="color:#909399;font-size:12px;margin:12px 0 0">
        提示：点击有课的格子可微调时间/教师/教室；预览模式下的橙色格子尚未落库。
      </p>
    </div>

    <!-- 正式课表列表：便于取消和看清全部条目 -->
    <div class="card" v-if="!previewMode" style="margin-top: 16px">
      <h3 style="margin-top: 0">排课明细（{{ filteredSchedules.length }} 条）</h3>
      <el-table :data="filteredSchedules" size="small" border max-height="400">
        <el-table-column prop="courseName" label="课程" min-width="120" />
        <el-table-column label="教师" min-width="100">
          <template #default="{ row }">{{ row.teacherName || teacherName(row.teacherId) }}</template>
        </el-table-column>
        <el-table-column label="教室" min-width="90">
          <template #default="{ row }">{{ row.roomNo || roomNo(row.classroomId) }}</template>
        </el-table-column>
        <el-table-column label="时间" min-width="130">
          <template #default="{ row }">周{{ days[row.weekDay - 1] }} {{ row.startSlot }}-{{ row.endSlot }}节</template>
        </el-table-column>
        <el-table-column label="周次" min-width="90">
          <template #default="{ row }">{{ row.weekStart }}-{{ row.weekEnd }}</template>
        </el-table-column>
        <el-table-column label="版本" prop="version" width="70" />
        <el-table-column label="操作" width="90" fixed="right">
          <template #default="{ row }">
            <el-button size="small" type="danger" link @click="removeSchedule(row)">取消</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- 微调弹窗 -->
    <el-dialog v-model="editVisible" title="微调排课" width="520px">
      <el-form :model="editForm" label-width="80px" v-if="editForm.id">
        <el-form-item label="教师">
          <el-select v-model="editForm.teacherId" style="width:100%">
            <el-option v-for="t in teachers" :key="t.id" :label="t.name" :value="t.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="教室">
          <el-select v-model="editForm.classroomId" style="width:100%">
            <el-option v-for="c in classrooms" :key="c.id" :label="`${c.roomNo}（${c.type}，${c.capacity}人）`" :value="c.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="星期">
          <el-select v-model="editForm.weekDay" style="width:100%">
            <el-option v-for="(d, i) in days" :key="i" :label="d" :value="i + 1" />
          </el-select>
        </el-form-item>
        <el-form-item label="节次">
          <el-col :span="11"><el-input-number v-model="editForm.startSlot" :min="1" :max="12" style="width:100%" /></el-col>
          <el-col :span="2" style="text-align:center">至</el-col>
          <el-col :span="11"><el-input-number v-model="editForm.endSlot" :min="1" :max="12" style="width:100%" /></el-col>
        </el-form-item>
        <el-form-item label="周次">
          <el-col :span="11"><el-input-number v-model="editForm.weekStart" :min="1" :max="20" style="width:100%" /></el-col>
          <el-col :span="2" style="text-align:center">至</el-col>
          <el-col :span="11"><el-input-number v-model="editForm.weekEnd" :min="1" :max="20" style="width:100%" /></el-col>
        </el-form-item>
        <el-alert type="info" :closable="false" title="保存前系统会自动做冲突检测；version 用于防止多人同时修改同一条。" />
      </el-form>
      <template #footer>
        <el-button @click="editVisible = false">取消</el-button>
        <el-button type="primary" :loading="editLoading" @click="saveEdit">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>
