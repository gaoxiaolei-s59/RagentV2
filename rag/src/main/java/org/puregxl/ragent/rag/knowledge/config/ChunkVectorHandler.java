package org.puregxl.ragent.rag.knowledge.config;

import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.sql.*;
import java.util.Arrays;

/** 使用 PostgreSQL 的 vector 文本输入输出格式，避免 JDBC 将浮点数组绑定为 SQL ARRAY。 */
public class ChunkVectorHandler extends BaseTypeHandler<float[]> {
    @Override
    public void setNonNullParameter(PreparedStatement statement, int index, float[] value, JdbcType type)
            throws SQLException {
        statement.setObject(index, Arrays.toString(value), Types.OTHER);
    }

    @Override
    public float[] getNullableResult(ResultSet rows, String name) throws SQLException {
        return parse(rows.getString(name));
    }

    @Override
    public float[] getNullableResult(ResultSet rows, int index) throws SQLException {
        return parse(rows.getString(index));
    }

    @Override
    public float[] getNullableResult(CallableStatement statement, int index) throws SQLException {
        return parse(statement.getString(index));
    }

    private float[] parse(String value) {
        if (value == null) {
            return null;
        }
        String[] components = value.substring(1, value.length() - 1).split(",");
        float[] vector = new float[components.length];
        for (int i = 0; i < components.length; i++) {
            vector[i] = Float.parseFloat(components[i]);
        }
        return vector;
    }
}
