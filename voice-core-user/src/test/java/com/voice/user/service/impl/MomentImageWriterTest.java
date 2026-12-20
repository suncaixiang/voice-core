package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.infrastructure.media.ImageScene;
import com.voice.user.dao.UserMomentImageMapper;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.dataobject.UserMomentImageDO;
import com.voice.user.service.MediaResourceService;
import com.voice.user.service.MediaReviewService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.time.LocalDateTime;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 验证多图批量预查、稳定占用顺序和展示排序。
 *
 * @author scx
 */
class MomentImageWriterTest {
    /** 模拟数据库以客户端倒序主键返回资源。 */
    private final List<MediaResourceDO> rows = LongStream.range(1, 10).mapToObj(id -> {
        var resource = new MediaResourceDO();
        resource.setId(10 - id);
        resource.setStatus("UPLOADED");
        resource.setObjectKey("moment/20261219/" + "a".repeat(31) + id + ".jpg");
        return resource;
    }).toList();
    /** 本次提交的对象键。 */
    private final List<String> keys = rows.stream().map(MediaResourceDO::getObjectKey).toList();
    /** 绑定记录。 */
    private final UserMomentImageMapper images = mock(UserMomentImageMapper.class);
    /** 条件领取和建单。 */
    private final MediaReviewService reviews = mock(MediaReviewService.class);
    /** 批量资源预查。 */
    private final MediaResourceService resources = mock(MediaResourceService.class);

    /** 真实装配，只替换持久化入口。 */
    private MomentImageWriter writer() {
        var writer = new MomentImageWriter();
        ReflectionTestUtils.setField(writer, "images", images);
        ReflectionTestUtils.setField(writer, "resources", resources);
        ReflectionTestUtils.setField(writer, "reviews", reviews);
        when(resources.list(ImageScene.MOMENT, keys)).thenReturn(rows);
        return writer;
    }

    /** 两次预查，按主键占用，按提交次序展示。 */
    @Test
    void bindsNineInIdOrder() {
        writer().bind(12L, keys, LocalDateTime.now());
        verify(resources).list(ImageScene.MOMENT, keys);
        verify(images).boundResources(rows.stream().map(MediaResourceDO::getId).toList());
        var captured = ArgumentCaptor.forClass(UserMomentImageDO.class);
        verify(images, org.mockito.Mockito.times(9)).insert(captured.capture());
        for (var image : captured.getAllValues()) {
            assertEquals(keys.get(image.getSort()), image.getObjectKey());
        }
        assertEquals(LongStream.range(1, 10).boxed().toList(),
                captured.getAllValues().stream().map(UserMomentImageDO::getResourceId).toList());
        var order = org.mockito.Mockito.inOrder(reviews);
        rows.reversed().forEach(row -> order.verify(reviews).open(row));
    }

    /** 末张已被占用时不应创建前八张审核单。 */
    @Test
    void checksWholeBatchBeforeClaim() {
        when(images.boundResources(rows.stream().map(MediaResourceDO::getId).toList())).thenReturn(List.of(1L));
        assertThrows(BizException.class, () -> writer().bind(12L, keys, LocalDateTime.now()));
        verifyNoInteractions(reviews);
    }
}
