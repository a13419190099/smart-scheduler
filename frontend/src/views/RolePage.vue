<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'

const rows = ref([])
const dialogVisible = ref(false)
const editing = ref(false)
const form = ref({})

async function load() {
  try { rows.value = await http.get('/api/roles') } catch (e) {}
}

function openCreate() { editing.value = false; form.value = {}; dialogVisible.value = true }
function openEdit(row) { editing.value = true; form.value = { ...row }; dialogVisible.value = true }

async function save() {
  try {
    if (editing.value) await http.put(`/api/roles/${form.value.id}`, form.value)
    else await http.post('/api/roles', form.value)
    ElMessage.success('保存成功')
    dialogVisible.value = false
    await load()
  } catch (e) {}
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(`确认删除角色 ${row.roleName}？有用户引用时会被拒绝。`, '提示', { type: 'warning' })
  } catch { return }
  try {
    await http.delete(`/api/roles/${row.id}`)
    ElMessage.success('删除成功')
    await load()
  } catch (e) {}
}

onMounted(load)
</script>

<template>
  <div class="page-container">
    <div class="page-header">
      <h2>角色管理</h2>
      <el-button type="primary" @click="openCreate">新增角色</el-button>
    </div>
    <div class="card">
      <el-table :data="rows" size="small" border stripe>
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column prop="roleName" label="角色名" min-width="140" />
        <el-table-column prop="code" label="编码" min-width="140" />
        <el-table-column prop="description" label="描述" min-width="200" />
        <el-table-column label="操作" width="140" fixed="right">
          <template #default="{ row }">
            <el-button size="small" link type="primary" @click="openEdit(row)">编辑</el-button>
            <el-button size="small" link type="danger" @click="remove(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-dialog v-model="dialogVisible" :title="(editing ? '编辑' : '新增') + '角色'" width="480px">
      <el-form :model="form" label-width="90px">
        <el-form-item label="角色名"><el-input v-model="form.roleName" /></el-form-item>
        <el-form-item label="编码"><el-input v-model="form.code" :disabled="editing" /></el-form-item>
        <el-form-item label="描述"><el-input v-model="form.description" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>
