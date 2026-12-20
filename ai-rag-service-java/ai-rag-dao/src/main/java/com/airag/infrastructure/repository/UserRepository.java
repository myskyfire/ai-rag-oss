package com.airag.infrastructure.repository;

import com.airag.infrastructure.entity.UserEntity;
import com.airag.infrastructure.mapper.UserMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Repository;

/** 平台用户仓储。 */
@Repository
public class UserRepository {

    private final UserMapper userMapper;

    public UserRepository(UserMapper userMapper) {
        this.userMapper = userMapper;
    }

    public UserEntity insert(UserEntity entity) {
        userMapper.insert(entity);
        return entity;
    }

    /** 按登录名查找（user_name 唯一）。 */
    public UserEntity findByUserName(String userName) {
        if (userName == null || userName.isBlank()) {
            return null;
        }
        return userMapper.selectOne(new LambdaQueryWrapper<UserEntity>()
                .eq(UserEntity::getUserName, userName)
                .last("limit 1"));
    }

    /** 按邮箱查找（email 唯一，对外身份锚点）。 */
    public UserEntity findByEmail(String email) {
        if (email == null || email.isBlank()) {
            return null;
        }
        return userMapper.selectOne(new LambdaQueryWrapper<UserEntity>()
                .eq(UserEntity::getEmail, email.trim())
                .last("limit 1"));
    }

    /** 按用户编码/工号查找（user_code 唯一，SSO 组织同步锚点）。 */
    public UserEntity findByUserCode(String userCode) {
        if (userCode == null || userCode.isBlank()) {
            return null;
        }
        return userMapper.selectOne(new LambdaQueryWrapper<UserEntity>()
                .eq(UserEntity::getUserCode, userCode.trim())
                .last("limit 1"));
    }

    public UserEntity findById(Long id) {
        return id == null ? null : userMapper.selectById(id);
    }

    /** 是否为数据库显式标记的平台超级管理员（独立链路，不受任何团队开关影响）。 */
    public boolean isPlatformAdmin(Long userId) {
        if (userId == null) {
            return false;
        }
        UserEntity user = findById(userId);
        return user != null && user.getIsPlatformAdmin() != null && user.getIsPlatformAdmin() == 1;
    }

    /** 查所有平台超级管理员的 userId（用于额度扩容申请提交通知）。 */
    public List<Long> listPlatformAdminIds() {
        List<UserEntity> admins = userMapper.selectList(new LambdaQueryWrapper<UserEntity>()
                .eq(UserEntity::getIsPlatformAdmin, 1));
        List<Long> ids = new ArrayList<>();
        if (admins != null) {
            for (UserEntity u : admins) {
                if (u.getId() != null) {
                    ids.add(u.getId());
                }
            }
        }
        return ids;
    }

    public boolean existsByUserName(String userName) {
        return findByUserName(userName) != null;
    }

    /** 统计匹配用户数（用于注册查重）。 */
    public Long selectCount(LambdaQueryWrapper<UserEntity> wrapper) {
        return userMapper.selectCount(wrapper);
    }

    public void updateById(UserEntity entity) {
        userMapper.updateById(entity);
    }
}
