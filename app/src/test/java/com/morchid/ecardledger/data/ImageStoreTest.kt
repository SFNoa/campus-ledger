package com.morchid.ecardledger.data

import android.content.Context
import android.graphics.Bitmap
import android.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImageStoreTest {

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `EXIF 方向矩阵正确识别正常与旋转镜像状态`() {
        assertNull(ImageStore.exifMatrixFor(ExifInterface.ORIENTATION_NORMAL))
        assertNull(ImageStore.exifMatrixFor(ExifInterface.ORIENTATION_UNDEFINED))
        assertNotNull(ImageStore.exifMatrixFor(ExifInterface.ORIENTATION_ROTATE_90))
        assertNotNull(ImageStore.exifMatrixFor(ExifInterface.ORIENTATION_ROTATE_180))
        assertNotNull(ImageStore.exifMatrixFor(ExifInterface.ORIENTATION_ROTATE_270))
        assertNotNull(ImageStore.exifMatrixFor(ExifInterface.ORIENTATION_FLIP_HORIZONTAL))
        assertNotNull(ImageStore.exifMatrixFor(ExifInterface.ORIENTATION_FLIP_VERTICAL))
        assertNotNull(ImageStore.exifMatrixFor(ExifInterface.ORIENTATION_TRANSPOSE))
        assertNotNull(ImageStore.exifMatrixFor(ExifInterface.ORIENTATION_TRANSVERSE))
    }

    @Test
    fun `竖拍照片应用 EXIF 90度和270度旋转后宽高摆正，正常方向零拷贝`() {
        val raw = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888)
        try {
            val same = ImageStore.applyExifOrientation(raw, ExifInterface.ORIENTATION_NORMAL)
            assertSame(raw, same)

            val rot90 = ImageStore.applyExifOrientation(raw, ExifInterface.ORIENTATION_ROTATE_90)
            assertEquals(100, rot90.width)
            assertEquals(200, rot90.height)
            rot90.recycle()

            val rot270 = ImageStore.applyExifOrientation(raw, ExifInterface.ORIENTATION_ROTATE_270)
            assertEquals(100, rot270.width)
            assertEquals(200, rot270.height)
            rot270.recycle()

            val rot180 = ImageStore.applyExifOrientation(raw, ExifInterface.ORIENTATION_ROTATE_180)
            assertEquals(200, rot180.width)
            assertEquals(100, rot180.height)
            rot180.recycle()
        } finally {
            raw.recycle()
        }
    }

    @Test
    fun `deleteRef 仅删除私有 images 目录内文件并防越界`() {
        val ctx = context()
        val imgDir = ImageStore.imagesDir(ctx).apply { mkdirs() }
        val inside = File(imgDir, "avatar-old.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val outside = File(ctx.filesDir, "other.txt").apply { writeText("keep") }

        assertFalse(ImageStore.deleteRef(ctx, "asset:aiwan1.jpg"))
        assertFalse(ImageStore.deleteRef(ctx, "file:${outside.absolutePath}"))
        assertTrue("目录外文件绝不能被误删", outside.exists())

        assertTrue(ImageStore.deleteRef(ctx, "file:${inside.absolutePath}"))
        assertFalse("目录内旧图应被删除", inside.exists())
        outside.delete()
    }

    @Test
    fun `pruneOrphans 清理未引用旧图同时保留当前头像与轮换图`() {
        val ctx = context()
        val imgDir = ImageStore.imagesDir(ctx).apply { mkdirs() }
        imgDir.listFiles()?.forEach { it.delete() }

        val activeHero = File(imgDir, "hero-active.jpg").apply { writeBytes(byteArrayOf(1)) }
        val activeAvatar = File(imgDir, "avatar-active.jpg").apply { writeBytes(byteArrayOf(2)) }
        val orphan1 = File(imgDir, "avatar-old-1.jpg").apply { writeBytes(byteArrayOf(3)) }
        val orphan2 = File(imgDir, "hero-old-2.jpg").apply { writeBytes(byteArrayOf(4)) }

        val deleted = ImageStore.pruneOrphans(
            ctx,
            listOf(
                "asset:aiwan1.jpg",
                "file:${activeHero.absolutePath}",
                "file:${activeAvatar.absolutePath}",
            ),
        )

        assertEquals(2, deleted)
        assertTrue(activeHero.exists())
        assertTrue(activeAvatar.exists())
        assertFalse(orphan1.exists())
        assertFalse(orphan2.exists())
    }
}
