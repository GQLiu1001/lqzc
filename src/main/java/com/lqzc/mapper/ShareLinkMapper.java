package com.lqzc.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lqzc.common.domain.ShareLink;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ShareLinkMapper extends BaseMapper<ShareLink> {

    @Update("""
            UPDATE share_link
               SET click_count = click_count + 1,
                   update_time = CURRENT_TIMESTAMP
             WHERE short_code = #{shortCode}
               AND status = 1
               AND (max_clicks IS NULL OR click_count < max_clicks)
            """)
    int incrementClickIfAllowed(@Param("shortCode") String shortCode);
}
