<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'

const rows = ref([])
const roles = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(10)
const loading = ref(false)
const dialogVisible = ref(false)
const editing = ref(false)
const form = ref({})

async function load() {
  loading.value = true
  try {
    const [data, rs] = await Promise.all([
      http.get('/api/users', { params: { page: page.value, size: size.value } }),
      http.get('/api/roles')
    ])
    rows.value = data.records || []
    total.value = data.total || 0
    roles.value = Array.isArray(rs) ? rs : (rs.records || [])
  } catch (e) {} finally { loading.value = false }
}

function roleName(id) { return roles.value.find(r => r.id === id)?.roleName || '-' }

function openCreate() {
  editing.value = false
  form.value = { status: 'ACTIVE', roleId: roles.value[0]?.id }
  dialogVisible.value = true
}

function openEdit(row) {
  editing.value = true
  form.value = { ...row }
  delete form.value.passwordHash
  dialogVisible.value = true
}

async function save() {
  try {
    if (editing.value) {
      const { id, ...body } = form.value
      await http.put(`/api/users/${id}`, body)
      ElMessage.success('修改成功')
    } else {
      await http.post('/api/users', form.value)
      ElMessage.success('新增成功')
    }
    dialogVisible.value = false
    await load()
  } catch (e) {}
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(`确认删除用户 ${row.username}？`, '提示', { type: 'warning' })
  } catch { return }
  try {
    await http.delete(`/api/users/${row.id}`)
    ElMessage.success('删除成功')
    await load()
  } catch (e) {}
}

async function changePassword(row) {
  try {
    const { value } = await ElMessageBox.prompt('请输入新密码', `修改 ${row.username} 的密码`, {
      inputType: 'password', inputPattern: /.{6,}/, inputErrorMessage: '密码至少 6 位'
    })
    await http.put(`/api/users/${row.id}/password`, { newPassword: value })
    ElMessage.success('密码已修改')
  } catch (e) {
    if (e !== 'cancel' && e?.message) ElMessage.error(e.message)
  }
}

onMounted(load)
</script>

<template>
  <div class="page-container">
    <div class="page-header">
      <h2>用户管理</h2>
      <el-button type="primary" @click="openCreate">新增用户</el-button>
    </div>
    <div class="card">
      <el-table :data="rows" v-loading="loading" size="small" border stripe>
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column prop="username" label="用户名" min-width="120" />
        <el-table-column prop="realName" label="姓名" min-width="120" />
        <el-table-column label="角色" min-width="120">
          <template #default="{ row }">{{ roleName(row.roleId) }}</template>
        </el-table-column>
        <el-table-column prop="status" label="状态" width="100" />
        <el-table-column label="操作" width="220" fixed="right">
          <template #default="{ row }">
            <el-button size="small" link type="primary" @click="openEdit(row)">编辑</el-button>
            <el-button size="small" link type="warning" @click="changePassword(row)">改密码</el-button>
            <el-button size="small" link type="danger" @click="remove(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination v-model:current-page="page" v-model:page-size="size" :total="total"
                     layout="total, sizes, prev, pager, next" :page-sizes="[10, 20, 50]"
                     style="margin-top:16px;justify-content:flex-end" @change="load" />
    </div>

    <el-dialog v-model="dialogVisible" :title="(editing ? '编辑' : '新增') + '用户'" width="500px">
      <el-form :model="form" label-width="90px">
        <el-form-item label="用户名">
          <el-input v-model="form.username" :disabled="editing" />
        </el-form-item>
        <el-form-item label="密码" v-if="!editing">
          <el-input v-model="form.password" type="password" placeholder="新增用户必填" />
        </el-form-item>
        <el-form-item label="姓名"><el-input v-model="form.realName" /></el-form-item>
        <el-form-item label="角色">
          <el-select v-model="form.roleId" style="width:100%">
            <el-option v-for="r in roles" :key="r.id" :label="r.roleName" :value="r.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="form.status" style="width:100%">
            <el-option label="ACTIVE" value="ACTIVE" />
            <el-option label="INACTIVE" value="INACTIVE" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>
