package cn.enlev.ainb.module.infra.api.file;

import cn.enlev.ainb.framework.common.util.object.BeanUtils;
import cn.enlev.ainb.module.infra.api.file.dto.FilePresignedGetRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FilePresignedUrlRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileRegisterReqDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileUsagePresignContext;
import cn.enlev.ainb.module.infra.service.file.FileService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.io.InputStream;
import java.util.Collection;
import java.util.List;

/**
 * 文件 API 实现类
 *
 * @author 芋道源码
 */
@Service
@Validated
public class FileApiImpl implements FileApi {

    @Resource
    private FileService fileService;

    @Override
    public String createFile(byte[] content, String name, String directory, String type) {
        return fileService.createFile(content, name, directory, type);
    }

    @Override
    public FileRespDTO uploadFile(byte[] content, String name, String directory, String type, String bizType) {
        return BeanUtils.toBean(fileService.uploadFile(content, name, directory, type, bizType), FileRespDTO.class);
    }

    @Override
    public FilePresignedUrlRespDTO presignPutUrl(String name, String directory) {
        return BeanUtils.toBean(fileService.presignPutUrl(name, directory), FilePresignedUrlRespDTO.class);
    }

    @Override
    public Long registerFile(FileRegisterReqDTO registerReqDTO) {
        return fileService.createFile(registerReqDTO);
    }

    @Override
    public List<FileRespDTO> getFileList(Collection<Long> ids) {
        return BeanUtils.toBean(fileService.getVisibleFileList(ids), FileRespDTO.class);
    }

    @Override
    public Long getFileSize(Long configId, String path) {
        return fileService.getFileSize(configId, path);
    }

    @Override
    public InputStream getFileContentStream(Long configId, String path) throws Exception {
        return fileService.getFileContentStream(configId, path);
    }

    @Override
    public FilePresignedGetRespDTO presignGetUrl(String url, Integer expirationSeconds,
                                                 FileUsagePresignContext context) {
        return fileService.presignGetUrl(url, expirationSeconds, context);
    }

}
