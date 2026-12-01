<script setup>
import { ref, computed, onMounted, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'

/** 通用 CRUD 页：根据路由 meta.resource 决定列定义和接口路径。 */
const route = useRoute()
const resource = computed(() => route.meta.resource)
const title = computed(() => route.meta.title)

// 各资源的表格列配置：prop 对应后端字段名
const columns = {
  teachers: [
    { prop: 'name', label: '姓名' },
    { prop: 'department', label: '院系' },
    { prop: 'title', label: '职称' },
    { prop: 'status', label: '状态' }
  ],
  classrooms: [
    { prop: 'roomNo', label: '教室编号' },
    { prop: 'building', label: '教学楼' },
    { prop: 'capacity', label: '容量' },
    { prop: 'type', label: '类型' },
    { prop: 'status', label: '状态' }
  ],
  courses: [
    { prop: 'termId', label: '学期ID' },
    { prop: 'courseCode', label: '课程代码' },
    { prop: 'courseName', label: '课程名称' },
    { prop: 'teacherId', label: '教师ID' },
    { prop: 'credit', label: '学分' },
    { prop: 'weeklyHours', label: '周学时' },
    { prop: 'studentCount', label: '学生数' },
    { prop: 'roomType', label: '教室类型' },
    { prop: 'status', label: '状态' }
  ],
  terms: [
    { prop: 'name', label: '学期名称' },
    { prop: 'startDate', label: '开始日期' },
    { prop: 'endDate', label: '结束日期' },
    { prop: 'weekCount', label: '周数' },
    { prop: 'status', label: '状态' }
  ],
  constraints: [
    { prop: 'ruleType', label: '规则类型' },
    { prop: 'targetType', label: '目标类型' },
    { prop: 'targetId', label: '目标ID' },
    { prop: 'ruleJson', label: '规则JSON' },
    { prop: 'priority', label: '优先级' },
    { prop: 'enabled', label: '启用' }
  ]
}

// 表单字段定义：type=select 需要 options
const fieldDefs = {
  teachers: [
    { prop: 'userId', label: '用户ID', type: 'number' },
    { prop: 'name', label: '姓名', required: true },
    { prop: 'department', label: '院系' },
    { prop: 'title', label: '职称' },
    { prop: 'status', label: '状态', type: 'select', options: ['ACTIVE', 'INACTIVE'] }
  ],
  classrooms: [
    { prop: 'roomNo', label: '教室编号', required: true },
    { prop: 'building', label: '教学楼' },
    { prop: 'capacity', label: '容量', type: 'number', required: true },
    { prop: 'type', label: '类型', type: 'select', options: ['普通', '阶梯', '机房', '实验室'] },
    { prop: 'status', label: '状态', type: 'select', options: ['ACTIVE', 'INACTIVE'] }
  ],
  courses: [
    { prop: 'termId', label: '学期ID', type: 'number', required: true },
    { prop: 'courseCode', label: '课程代码', required: true },
    { prop: 'courseName', label: '课程名称', required: true },
    { prop: 'teacherId', label: '教师ID', type: 'number', required: true },
    { prop: 'credit', label: '学分', type: 'number' },
    { prop: 'weeklyHours', label: '周学时', type: 'number', required: true },
    { prop: 'studentCount', label: '学生数', type: 'number', required: true },
    { prop: 'roomType', label: '教室类型', type: 'select', options: ['普通', '阶梯', '机房', '实验室'] },
    { prop: 'status', label: '状态', type: 'select', options: ['ACTIVE', 'INACTIVE'] }
  ],
  terms: [
    { prop: 'name', label: '学期名称', required: true },
    { prop: 'startDate', label: '开始日期', type: 'date' },
    { prop: 'endDate', label: '结束日期', type: 'date' },
    { prop: 'weekCount', label: '周数', type: 'number' },
    { prop: 'status', label: '状态', type: 'select', options: ['ACTIVE', 'INACTIVE'] }
  ],
  constraints: [
    { prop: 'ruleType', label: '规则类型', type: 'select', options: ['TEACHER_ONLY_AVAILABLE', 'TEACHER_UNAVAILABLE', 'ROOM_UNAVAILABLE', 'CAPACITY'], required: true },
    { prop: 'targetType', label: '目标类型', type: 'select', options: ['TEACHER', 'CLASSROOM'], required: true },
    { prop: 'targetId', label: '目标ID', type: 'number', required: true },
    { prop: 'ruleJson', label: '规则JSON', required: true },
    { prop: 'priority', label: '优先级', type: 'number' },
    { prop: 'enabled', label: '启用', type: 'select', options: [1, 0] }
  ]
}

const rows = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(10)
const loading = ref(false)
const dialogVisible = ref(false)
const editing = ref(false)
const form = ref({})

const cols = computed(() => columns[resource.value] || [])
const fields = computed(() => fieldDefs[resource.value] || [])
const apiPath = computed(() => `/api/${resource.value}`)

async function load() {
  loading.value = true
  try {
    const data = await http.get(apiPath.value, { params: { page: page.value, size: size.value } })
    rows.value = data.records || []
    total.value = data.total || 0
  } catch (e) {} finally { loading.value = false }
}

function openCreate() {
  editing.value = false
  form.value = {}
  dialogVisible.value = true
}

function openEdit(row) {
  editing.value = true
  form.value = { ...row }
  dialogVisible.value = true
}

async function save() {
  try {
    if (editing.value) {
      await http.put(`${apiPath.value}/${form.value.id}`, form.value)
      ElMessage.success('修改成功')
    } else {
      const body = { ...form.value }
      delete body.id
      await http.post(apiPath.value, body)
      ElMessage.success('新增成功')
    }
    dialogVisible.value = false
    await load()
  } catch (e) {}
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(`确认删除 ID=${row.id} 这条记录？`, '提示', { type: 'warning' })
  } catch { return }
  try {
    await http.delete(`${apiPath.value}/${row.id}`)
    ElMessage.success('删除成功')
    await load()
  } catch (e) {}
}

watch(resource, () => { page.value = 1; load() })
onMounted(load)
</script>

<template>
  <div class="page-container">
    <div class="page-header">
      <h2>{{ title }}</h2>
      <el-button type="primary" @click="openCreate">新增</el-button>
    </div>
    <div class="card">
      <el-table :data="rows" v-loading="loading" size="small" border stripe>
        <el-table-column v-for="c in cols" :key="c.prop" :prop="c.prop" :label="c.label" min-width="110" show-overflow-tooltip />
        <el-table-column label="操作" width="140" fixed="right">
          <template #default="{ row }">
            <el-button size="small" link type="primary" @click="openEdit(row)">编辑</el-button>
            <el-button size="small" link type="danger" @click="remove(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination v-model:current-page="page" v-model:page-size="size" :total="total"
                     layout="total, sizes, prev, pager, next" :page-sizes="[10, 20, 50]"
                     style="margin-top:16px;justify-content:flex-end" @change="load" />
    </div>

    <el-dialog v-model="dialogVisible" :title="(editing ? '编辑' : '新增') + title" width="560px">
      <el-form :model="form" label-width="110px">
        <el-form-item v-for="f in fields" :key="f.prop" :label="f.label">
          <el-select v-if="f.type === 'select'" v-model="form[f.prop]" style="width:100%">
            <el-option v-for="opt in f.options" :key="opt" :label="opt" :value="opt" />
          </el-select>
          <el-input-number v-else-if="f.type === 'number'" v-model="form[f.prop]" style="width:100%" />
          <el-date-picker v-else-if="f.type === 'date'" v-model="form[f.prop]" type="date" value-format="YYYY-MM-DD" style="width:100%" />
          <el-input v-else v-model="form[f.prop]" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>
