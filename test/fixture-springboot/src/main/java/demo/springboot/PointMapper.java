package demo.springboot;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

/** selectList comes from BaseMapper; xmlValue from the mapper XML. */
public interface PointMapper extends BaseMapper<Point> {
    String xmlValue();
}
