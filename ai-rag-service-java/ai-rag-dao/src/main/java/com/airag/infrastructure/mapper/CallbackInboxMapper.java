package com.airag.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.airag.infrastructure.entity.CallbackInboxEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface CallbackInboxMapper extends BaseMapper<CallbackInboxEntity> {

    @Insert("INSERT IGNORE INTO kb_callback_inbox "
            + "(caller_sys_id, callback_id, callback_type, task_code, payload_digest) "
            + "VALUES (#{callerSysId}, #{callbackId}, #{callbackType}, #{taskCode}, #{payloadDigest})")
    int insertIfAbsent(@Param("callerSysId") String callerSysId,
                       @Param("callbackId") String callbackId,
                       @Param("callbackType") String callbackType,
                       @Param("taskCode") String taskCode,
                       @Param("payloadDigest") String payloadDigest);
}
