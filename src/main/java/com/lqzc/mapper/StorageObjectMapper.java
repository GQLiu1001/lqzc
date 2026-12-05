package com.lqzc.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lqzc.common.domain.StorageObject;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface StorageObjectMapper extends BaseMapper<StorageObject> {

    @Update("""
            UPDATE storage_object
               SET reference_count = reference_count + 1,
                   status = 1,
                   update_time = CURRENT_TIMESTAMP
             WHERE id = #{id}
            """)
    int incrementRefCount(@Param("id") Long id);

    @Update("""
            UPDATE storage_object
               SET reference_count = reference_count - 1,
                   update_time = CURRENT_TIMESTAMP
             WHERE id = #{id}
               AND reference_count > 0
            """)
    int decrementRefCount(@Param("id") Long id);
}
