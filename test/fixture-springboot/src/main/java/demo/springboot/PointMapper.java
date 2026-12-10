package demo.springboot;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/** selectList comes from BaseMapper; xmlValue from the mapper XML. */
@Mapper
public interface PointMapper extends BaseMapper<Point> {
    String xmlValue();
}
