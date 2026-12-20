package org.puregxl.ragent.rag.knowledge.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.ToNumberPolicy;
import com.google.gson.reflect.TypeToken;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.sql.*;
import java.util.Map;

/** 仅对切片来源字段启用，在 PostgreSQL JSONB 与普通 Java Map 之间转换。 */
public class ChunkMetadataHandler extends BaseTypeHandler<Map<String, Object>> {
    private static final Gson JSON = new GsonBuilder().setObjectToNumberStrategy(ToNumberPolicy.LONG_OR_DOUBLE).create();
    private static final TypeToken<Map<String, Object>> TYPE = new TypeToken<>() {};

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, Map<String, Object> value, JdbcType type)
            throws SQLException {
        ps.setObject(i, JSON.toJson(value), Types.OTHER);
    }

    @Override
    public Map<String, Object> getNullableResult(ResultSet rs, String name) throws SQLException {
        return JSON.fromJson(rs.getString(name), TYPE);
    }

    @Override
    public Map<String, Object> getNullableResult(ResultSet rs, int index) throws SQLException {
        return JSON.fromJson(rs.getString(index), TYPE);
    }

    @Override
    public Map<String, Object> getNullableResult(CallableStatement cs, int index) throws SQLException {
        return JSON.fromJson(cs.getString(index), TYPE);
    }
}
