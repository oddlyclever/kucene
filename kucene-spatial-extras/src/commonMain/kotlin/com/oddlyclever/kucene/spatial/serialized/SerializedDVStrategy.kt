package com.oddlyclever.kucene.spatial.serialized

import com.oddlyclever.kucene.BinaryDocValuesField
import com.oddlyclever.kucene.ConstantScoreScorer
import com.oddlyclever.kucene.ConstantScoreWeight
import com.oddlyclever.kucene.DoubleValuesSource
import com.oddlyclever.kucene.spatial.prefix.scorerSupplierOf
import com.oddlyclever.kucene.Field
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.QueryVisitor
import com.oddlyclever.kucene.ScoreMode
import com.oddlyclever.kucene.ScorerSupplier
import com.oddlyclever.kucene.Weight
import com.oddlyclever.kucene.spatial.ShapeValues
import com.oddlyclever.kucene.spatial.ShapeValuesSource
import com.oddlyclever.kucene.spatial.SpatialStrategy
import com.oddlyclever.kucene.spatial.query.SpatialArgs
import com.oddlyclever.kucene.spatial.shape.BinaryCodec
import com.oddlyclever.kucene.spatial.shape.Point
import com.oddlyclever.kucene.spatial.shape.Shape
import com.oddlyclever.kucene.spatial.shape.SpatialContext
import com.oddlyclever.kucene.spatial.util.DistanceToShapeValueSource
import com.oddlyclever.kucene.spatial.util.ShapeValuesPredicate
import com.oddlyclever.kucene.store.index.BinaryDocValues
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.TwoPhaseIterator

/**
 * Spatial strategy serializing each shape into a [BinaryDocValuesField] using [BinaryCodec],
 * matching Apache Lucene's `org.apache.lucene.spatial.serialized.SerializedDVStrategy`.
 *
 * Typically paired with an indexed grid strategy in
 * [com.oddlyclever.kucene.spatial.composite.CompositeSpatialStrategy] so fast prefix-tree
 * approximations are verified against exact serialized geometry.
 */
public open class SerializedDVStrategy(
    ctx: SpatialContext,
    fieldName: String,
) : SpatialStrategy(ctx, fieldName) {
    override fun createIndexableFields(shape: Shape): Array<Field> {
        val bytes = ctx.getBinaryCodec().writeShape(shape)
        return arrayOf(BinaryDocValuesField(getFieldName(), bytes))
    }

    override fun makeDistanceValueSource(
        queryPoint: Point,
        multiplier: Double,
    ): DoubleValuesSource =
        DistanceToShapeValueSource(makeShapeValueSource(), queryPoint, multiplier, ctx)
            .asDoubleValuesSource()

    /** Builds a sequential-scan verification query evaluating exact [BinaryDocValues] shapes. */
    override fun makeQuery(args: SpatialArgs): Query {
        val shapeValuesSource = makeShapeValueSource()
        val predicate = ShapeValuesPredicate(shapeValuesSource, args.operation, args.shape)
        return PredicateValueSourceQuery(predicate)
    }

    /** Returns a [ShapeValuesSource] decoding each document's serialized [Shape] from DocValues. */
    public fun makeShapeValueSource(): ShapeValuesSource =
        ShapeDocValueSource(getFieldName(), ctx.getBinaryCodec())

    private class ShapeDocValueSource(
        private val fieldName: String,
        private val binaryCodec: BinaryCodec,
    ) : ShapeValuesSource() {
        override fun getValues(ctx: LeafReaderContext): ShapeValues {
            val dv: BinaryDocValues? = ctx.reader.binaryDocValues(fieldName)
            return object : ShapeValues() {
                override fun advanceExact(doc: Int): Boolean =
                    dv != null && dv.advanceExact(doc)

                override fun value(): Shape =
                    binaryCodec.readShape(dv!!.binaryValue())
            }
        }

        override fun equals(other: Any?): Boolean =
            this === other || (other is ShapeDocValueSource && fieldName == other.fieldName)

        override fun hashCode(): Int = fieldName.hashCode()
    }

    internal class PredicateValueSourceQuery(
        private val predicateValueSource: ShapeValuesPredicate,
    ) : Query {
        override fun createWeight(
            searcher: IndexSearcher,
            scoreMode: ScoreMode,
            boost: Float,
        ): Weight = object : ConstantScoreWeight(this, boost) {
            override fun scorerSupplier(context: LeafReaderContext): ScorerSupplier {
                val maxDoc = context.reader.maxDoc
                val approximation = DocIdSetIterator.all(maxDoc)
                val pv = predicateValueSource.getValues(context)
                val twoPhase = object : TwoPhaseIterator(approximation) {
                    override fun matches(): Boolean = pv.advanceExact(approximation.docID())
                    override fun matchCost(): Float = 100f
                }
                return scorerSupplierOf(ConstantScoreScorer(score(), scoreMode, twoPhase))
            }

            override fun isCacheable(ctx: LeafReaderContext): Boolean = true
        }

        override fun visit(visitor: QueryVisitor) {
            visitor.visitLeaf(this)
        }

        override fun equals(other: Any?): Boolean =
            this === other || (other is PredicateValueSourceQuery && predicateValueSource == other.predicateValueSource)

        override fun hashCode(): Int = predicateValueSource.hashCode()

        override fun toString(): String = "PredicateValueSourceQuery($predicateValueSource)"
    }
}
