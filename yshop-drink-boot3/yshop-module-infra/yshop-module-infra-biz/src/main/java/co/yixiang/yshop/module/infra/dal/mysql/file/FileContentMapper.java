package co.yixiang.yshop.module.infra.dal.mysql.file;

import co.yixiang.yshop.module.infra.dal.dataobject.file.FileContentDO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface FileContentMapper extends BaseMapper<FileContentDO> {

    @org.apache.ibatis.annotations.Select("SELECT COUNT(*) FROM infra_file_content WHERE path=#{path} AND HEX(LEFT(path,LENGTH('_cocoflash_product_private/')))=HEX('_cocoflash_product_private/')")
    int countRestrictedProductPath(@org.apache.ibatis.annotations.Param("path") String path);

    default void deleteByConfigIdAndPath(Long configId, String path) {
        this.delete(new LambdaQueryWrapper<FileContentDO>()
                .eq(FileContentDO::getConfigId, configId)
                .eq(FileContentDO::getPath, path));
    }

    default List<FileContentDO> selectListByConfigIdAndPath(Long configId, String path) {
        return selectList(new LambdaQueryWrapper<FileContentDO>()
                .eq(FileContentDO::getConfigId, configId)
                .eq(FileContentDO::getPath, path));
    }

}
