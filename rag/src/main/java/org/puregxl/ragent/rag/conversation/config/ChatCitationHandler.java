package org.puregxl.ragent.rag.conversation.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.ToNumberPolicy;
import com.google.gson.reflect.TypeToken;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.puregxl.ragent.rag.conversation.model.ChatCitation;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;

/** 仅用于轮次中的引用列表，避免 PostgreSQL 将 JSONB 参数识别为字符串。 */
public class ChatCitationHandler extends BaseTypeHandler<List<ChatCitation>> {
    private static final Gson JSON = new GsonBuilder().setObjectToNumberStrategy(ToNumberPolicy.LONG_OR_DOUBLE).create();
    private static final TypeToken<List<ChatCitation>> TYPE = new TypeToken<>() {};

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, List<ChatCitation> value, JdbcType type)
            throws SQLException {
        ps.setObject(i, JSON.toJson(value), Types.OTHER);
    }

    @Override
    public List<ChatCitation> getNullableResult(ResultSet rs, String name) throws SQLException {
        return JSON.fromJson(rs.getString(name), TYPE);
    }

    @Override
    public List<ChatCitation> getNullableResult(ResultSet rs, int index) throws SQLException {
        return JSON.fromJson(rs.getString(index), TYPE);
    }

    @Override
    public List<ChatCitation> getNullableResult(CallableStatement cs, int index) throws SQLException {
        return JSON.fromJson(cs.getString(index), TYPE);
    }
}
