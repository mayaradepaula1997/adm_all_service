package com.project.adm_all_service.repository;

import com.project.adm_all_service.model.Collaborator;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface CollaboratorRepository extends JpaRepository<Collaborator, Long>, JpaSpecificationExecutor<Collaborator> {

    boolean existsByCpf(String cpf);

    Page<Collaborator> findByEnterprises_Id(Long enterpriseId, Pageable pageable);

    Page<Collaborator> findByCity_Id(Long cityId, Pageable pageable);

    Page<Collaborator> findByEnterprises_IdAndCity_Id(Long enterpriseId, Long cityId, Pageable pageable);

    @Query(
        "SELECT DISTINCT c FROM Collaborator c " +
        "LEFT JOIN FETCH c.city " +
        "LEFT JOIN FETCH c.enterprises " +
        "WHERE c.id IN :ids"
    )
    List<Collaborator> findAllWithCityAndEnterprisesByIdIn(@Param("ids") Collection<Long> ids);
}
