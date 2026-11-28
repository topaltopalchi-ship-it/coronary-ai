package com.coronaryai.imaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ProjectiveTransformTest {

    @Test
    fun mapsFourCornersToDestinationRectangle() {
        val quad = ImageQuad(
            topLeft = Point2D(20.0, 10.0),
            topRight = Point2D(180.0, 30.0),
            bottomRight = Point2D(160.0, 140.0),
            bottomLeft = Point2D(35.0, 120.0)
        )
        val transform = ProjectiveTransform.fromQuadToRectangle(quad, 300, 200)
        val mapped = quad.pointsClockwise().map(transform::map)
        val expected = listOf(
            Point2D(0.0, 0.0),
            Point2D(300.0, 0.0),
            Point2D(300.0, 200.0),
            Point2D(0.0, 200.0)
        )

        mapped.zip(expected).forEach { (actual, target) ->
            assertEquals(target.x, actual.x, 1e-6)
            assertEquals(target.y, actual.y, 1e-6)
        }
    }

    @Test
    fun rectangleMappingIsEquivalentToIndependentScaling() {
        val quad = ImageQuad(
            Point2D(0.0, 0.0),
            Point2D(100.0, 0.0),
            Point2D(100.0, 50.0),
            Point2D(0.0, 50.0)
        )
        val transform = ProjectiveTransform.fromQuadToRectangle(quad, 200, 100)
        val point = transform.map(Point2D(25.0, 10.0))

        assertEquals(50.0, point.x, 1e-6)
        assertEquals(20.0, point.y, 1e-6)
    }

    @Test
    fun inverseMapsDestinationPointBackToSource() {
        val quad = ImageQuad(
            Point2D(20.0, 10.0),
            Point2D(180.0, 30.0),
            Point2D(160.0, 140.0),
            Point2D(35.0, 120.0)
        )
        val transform = ProjectiveTransform.fromQuadToRectangle(quad, 300, 200)
        val original = Point2D(90.0, 70.0)
        val restored = transform.inverse().map(transform.map(original))

        assertEquals(original.x, restored.x, 1e-5)
        assertEquals(original.y, restored.y, 1e-5)
    }

    @Test
    fun rejectsSelfIntersectingOrDegenerateCorners() {
        assertThrows(IllegalArgumentException::class.java) {
            ProjectiveTransform.fromQuadToRectangle(
                ImageQuad(
                    Point2D(0.0, 0.0),
                    Point2D(100.0, 100.0),
                    Point2D(100.0, 0.0),
                    Point2D(0.0, 100.0)
                ),
                100,
                100
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProjectiveTransform.fromQuadToRectangle(
                ImageQuad(
                    Point2D(0.0, 0.0),
                    Point2D(10.0, 0.0),
                    Point2D(20.0, 0.0),
                    Point2D(30.0, 0.0)
                ),
                100,
                100
            )
        }
    }

    @Test
    fun rejectsInvalidDestinationSize() {
        assertThrows(IllegalArgumentException::class.java) {
            ProjectiveTransform.fromQuadToRectangle(
                ImageQuad(
                    Point2D(0.0, 0.0),
                    Point2D(10.0, 0.0),
                    Point2D(10.0, 10.0),
                    Point2D(0.0, 10.0)
                ),
                1,
                100
            )
        }
    }
}
