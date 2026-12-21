package vn.iotstar.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import vn.iotstar.entity.SupportUser;

import java.util.Optional;

@Repository
public interface SupportUserRepository extends JpaRepository<SupportUser, Long> {
    Optional<SupportUser> findByEmailIgnoreCase(String email);

    boolean existsByEmailIgnoreCase(String email);
}
