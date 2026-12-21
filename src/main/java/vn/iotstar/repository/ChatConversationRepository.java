package vn.iotstar.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.iotstar.entity.ChatConversation;
import vn.iotstar.entity.ConversationStatus;

import java.util.List;
import java.util.Optional;

@Repository
public interface ChatConversationRepository extends JpaRepository<ChatConversation, Long> {

    @Query("select c from ChatConversation c left join fetch c.assignedAgent where c.roomCode = :roomCode")
    Optional<ChatConversation> findByRoomCodeWithAgent(@Param("roomCode") String roomCode);

    Optional<ChatConversation> findByRoomCode(String roomCode);

    @Query("select c from ChatConversation c left join fetch c.assignedAgent " +
            "where (:status is null or c.status = :status) " +
            "and (:keyword is null or :keyword = '' " +
            "  or lower(c.customerName) like lower(concat('%', :keyword, '%')) escape '\\' " +
            "  or lower(c.customerEmail) like lower(concat('%', :keyword, '%')) escape '\\' " +
            "  or lower(c.roomCode) like lower(concat('%', :keyword, '%')) escape '\\' " +
            "  or lower(c.topic) like lower(concat('%', :keyword, '%')) escape '\\') " +
            "order by c.lastMessageAt desc")
    List<ChatConversation> searchWithAgent(@Param("status") ConversationStatus status,
                                           @Param("keyword") String keyword);
}
