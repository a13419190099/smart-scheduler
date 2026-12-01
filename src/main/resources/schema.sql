-- ============================================================
-- 智能排课系统 建表脚本（依据 W4 架构设计模板定稿第 3 节）
-- 幂等设计：CREATE TABLE IF NOT EXISTS + INSERT IGNORE，应用每次启动都可安全执行。
-- 与定稿的一处必要补充：course 增加 room_type 字段，用于 R4 教室类型严格匹配。
-- ============================================================

CREATE TABLE IF NOT EXISTS term (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  name VARCHAR(64) NOT NULL,
  start_date DATE,
  end_date DATE,
  week_count INT DEFAULT 16,
  status VARCHAR(16) DEFAULT 'ACTIVE',
  UNIQUE KEY uk_term_name (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学期';

CREATE TABLE IF NOT EXISTS role (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  role_name VARCHAR(64) NOT NULL,
  code VARCHAR(32) NOT NULL,
  description VARCHAR(255),
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_role_code (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色';

CREATE TABLE IF NOT EXISTS `user` (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  username VARCHAR(64) NOT NULL,
  password_hash VARCHAR(128) NOT NULL,
  real_name VARCHAR(64),
  role_id BIGINT,
  status VARCHAR(16) DEFAULT 'ACTIVE',
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uk_user_username (username),
  KEY idx_user_role (role_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户';

CREATE TABLE IF NOT EXISTS teacher (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  user_id BIGINT,
  name VARCHAR(64) NOT NULL,
  department VARCHAR(64),
  title VARCHAR(64),
  status VARCHAR(16) DEFAULT 'ACTIVE',
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_teacher_user (user_id),
  KEY idx_teacher_dept (department)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='教师';

CREATE TABLE IF NOT EXISTS classroom (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  room_no VARCHAR(32) NOT NULL,
  building VARCHAR(64),
  capacity INT NOT NULL,
  type VARCHAR(32) NOT NULL,
  status VARCHAR(16) DEFAULT 'ACTIVE',
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_room_no_building (room_no, building),
  KEY idx_classroom_type (type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='教室';

CREATE TABLE IF NOT EXISTS course (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  term_id BIGINT COMMENT '所属学期：课程按学期归属，避免跨学期混排与重复 confirm 追加排课',
  course_code VARCHAR(64) NOT NULL,
  course_name VARCHAR(128) NOT NULL,
  teacher_id BIGINT NOT NULL,
  credit INT DEFAULT 0,
  weekly_hours INT NOT NULL,
  student_count INT NOT NULL,
  room_type VARCHAR(32) DEFAULT '普通' COMMENT '课程要求的教室类型，R4 严格匹配用',
  status VARCHAR(16) DEFAULT 'ACTIVE',
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uk_course_code (course_code),
  KEY idx_course_teacher (teacher_id),
  KEY idx_course_term (term_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='课程';

CREATE TABLE IF NOT EXISTS schedule (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  term_id BIGINT NOT NULL,
  course_id BIGINT NOT NULL,
  teacher_id BIGINT NOT NULL,
  classroom_id BIGINT NOT NULL,
  week_day TINYINT NOT NULL COMMENT '1=周一 ... 7=周日',
  start_slot TINYINT NOT NULL COMMENT '起始节，含端点',
  end_slot TINYINT NOT NULL COMMENT '结束节，含端点',
  week_start INT NOT NULL COMMENT '起始周，含端点',
  week_end INT NOT NULL COMMENT '结束周，含端点',
  status VARCHAR(16) DEFAULT 'ACTIVE',
  version INT DEFAULT 0 COMMENT '乐观锁版本号',
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  -- 定稿要求不同学期互不干扰，故把 term_id 放进唯一索引首列。
  UNIQUE KEY uk_teacher_slot (term_id, teacher_id, week_day, start_slot, week_start),
  UNIQUE KEY uk_room_slot (term_id, classroom_id, week_day, start_slot, week_start),
  KEY idx_schedule_query (term_id, week_day, start_slot),
  KEY idx_schedule_overlap (term_id, teacher_id, classroom_id, week_day)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='排课结果';

CREATE TABLE IF NOT EXISTS constraint_rule (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  rule_type VARCHAR(64) NOT NULL COMMENT 'TEACHER_ONLY_AVAILABLE / TEACHER_UNAVAILABLE / ROOM_UNAVAILABLE / CAPACITY',
  target_type VARCHAR(32) NOT NULL COMMENT 'TEACHER / CLASSROOM',
  target_id BIGINT NOT NULL,
  rule_json VARCHAR(1024) NOT NULL COMMENT '如 {"weekDays":[1]}',
  priority INT DEFAULT 0,
  enabled TINYINT DEFAULT 1,
  updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  KEY idx_rule_type (rule_type, enabled)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='排课约束规则';

CREATE TABLE IF NOT EXISTS audit_log (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  operator_id BIGINT,
  operation VARCHAR(64) NOT NULL,
  target_type VARCHAR(64),
  target_id BIGINT,
  detail_json VARCHAR(2048),
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  KEY idx_audit_operator (operator_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='审计日志';

-- ============================================================
-- 演示数据：与算法文档 8.1 场景一致（3 门课 / 3 间教室 / 2 位教师）
-- ============================================================
INSERT IGNORE INTO term (id, name, start_date, end_date, week_count, status)
VALUES (1, '2026-2027学年第一学期', '2026-09-01', '2027-01-15', 16, 'ACTIVE');

INSERT IGNORE INTO role (id, role_name, code, description)
VALUES (1, '管理员', 'ADMIN', '教务员'), (2, '教师', 'TEACHER', '任课教师');

-- 默认管理员：首次用 admin123 登录时，AuthService 自动把明文升级为 BCrypt 哈希。
-- 注意：只在首次插入时写入；已有用户改过密码后重启不会被覆盖。
INSERT IGNORE INTO `user` (id, username, password_hash, real_name, role_id, status)
VALUES (1, 'admin', 'admin123', '教务管理员', 1, 'ACTIVE');

INSERT IGNORE INTO teacher (id, user_id, name, department, title, status)
VALUES (1, NULL, 'T1 高数教师', '数学系', '教授', 'ACTIVE'),
       (2, NULL, 'T2 计算机教师', '计算机系', '讲师', 'ACTIVE');

INSERT IGNORE INTO classroom (id, room_no, building, capacity, type, status)
VALUES (1, 'R101', '教学楼A', 30, '普通', 'ACTIVE'),
       (2, 'R201', '教学楼B', 120, '阶梯', 'ACTIVE'),
       (3, 'R301', '实验楼', 40, '机房', 'ACTIVE');

-- 老库迁移：已存在的 course 表补 term_id 列（MySQL 8 无 ADD COLUMN IF NOT EXISTS，用信息模式判断）。
-- Spring Boot 的 sql.init 会逐条执行；PREPARE 的动态 SQL 在无列时加列、有列时空操作。
SET @has_term_col = (SELECT COUNT(*) FROM information_schema.COLUMNS
                     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'course' AND COLUMN_NAME = 'term_id');
SET @ddl = IF(@has_term_col = 0,
              'ALTER TABLE course ADD COLUMN term_id BIGINT NULL COMMENT ''所属学期'' AFTER id, ADD KEY idx_course_term (term_id)',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
-- 存量课程归到默认学期 1；新插入的课程由前端表单显式指定。
UPDATE course SET term_id = 1 WHERE term_id IS NULL;

INSERT IGNORE INTO course (id, term_id, course_code, course_name, teacher_id, credit, weekly_hours, student_count, room_type, status)
VALUES (1, 1, 'MATH001', '高等数学', 1, 4, 4, 60, '阶梯', 'ACTIVE'),
       (2, 1, 'JAVA001', 'Java程序设计', 2, 4, 4, 35, '机房', 'ACTIVE'),
       (3, 1, 'ENG001', '大学英语', 2, 2, 2, 30, '普通', 'ACTIVE');

-- 一条默认关闭的硬约束示例：开启后 T2 只能在周一到校。
INSERT IGNORE INTO constraint_rule (id, rule_type, target_type, target_id, rule_json, priority, enabled)
VALUES (1, 'TEACHER_ONLY_AVAILABLE', 'TEACHER', 2, '{"weekDays":[1]}', 1, 0);
