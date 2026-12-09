package com.project.adm_all_service.repository;

import com.project.adm_all_service.enums.StatusLaunch;
import com.project.adm_all_service.model.Collaborator;
import com.project.adm_all_service.model.LaunchAppointment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

public interface LaunchAppointmentRepository extends JpaRepository<LaunchAppointment, Long> {

    //Busca todos os lançamentos que um determinado apontamento
    List<LaunchAppointment> findByNoteIndicatorId(Long noteIndicatorId);

    //Busca todos os lançametos de um determinado colaborador
    List<LaunchAppointment> findByCollaboratorId(Long collaboratorId);

    //Verifica se existe uma lançamento com aquele determinado apontamento e aquele determinando colaborador
    //Não deixar cadastrar duas vezes o mesmo colaborador em um lançamento
    boolean existsByNoteIndicatorIdAndCollaboratorId(Long noteIndicatorId, Long collaboratorId);

    boolean existsByCollaboratorAndNoteIndicatorAppointmentDate(Collaborator collaborator, LocalDate appointmentDate);

    boolean existsByCollaboratorAndNoteIndicatorAppointmentDateAndNoteIndicatorEnterprise(Collaborator collaborator, LocalDate appointmentDate, com.project.adm_all_service.model.Enterprise enterprise);

    /**
     * Busca lançamentos pelo colaborador e data — retorna lista pois o colaborador
     * pode ter lançamentos em múltiplas empresas na mesma data.
     */
    List<LaunchAppointment> findByCollaborator_IdAndNoteIndicator_AppointmentDate(
            Long collaboratorId, LocalDate appointmentDate);

    /**
     * Busca lançamentos pelos IDs já carregando o apontamento e a empresa — usado para salvar
     * o valor da diária por lançamento (suporta mais de um lançamento por colaborador/dia).
     */
    @org.springframework.data.jpa.repository.Query(
        "SELECT la FROM LaunchAppointment la " +
        "JOIN FETCH la.noteIndicator ni " +
        "JOIN FETCH ni.enterprise " +
        "WHERE la.id IN :ids"
    )
    List<LaunchAppointment> findAllWithEnterpriseByIdIn(
            @org.springframework.data.repository.query.Param("ids") Collection<Long> ids);

    /**
     * Retorna os pares colaborador + data com mais de um lançamento com o status informado
     * (em qualquer empresa) dentro do período — usado para identificar dobras.
     */
    @org.springframework.data.jpa.repository.Query(
        "SELECT la.collaborator.id AS collaboratorId, ni.appointmentDate AS appointmentDate " +
        "FROM LaunchAppointment la " +
        "JOIN la.noteIndicator ni " +
        "WHERE ni.appointmentDate BETWEEN :start AND :end " +
        "AND la.statusLaunch = :status " +
        "GROUP BY la.collaborator.id, ni.appointmentDate " +
        "HAVING COUNT(la.id) > 1"
    )
    List<DoubleShiftProjection> findDoubleShiftsByPeriod(
            @org.springframework.data.repository.query.Param("start") LocalDate start,
            @org.springframework.data.repository.query.Param("end") LocalDate end,
            @org.springframework.data.repository.query.Param("status") StatusLaunch status);
    /**
     * Busca todos os lançamentos de um período (para o bulk summary).
     * Usa JOIN FETCH para evitar N+1 ao acessar collaborator e noteIndicator.
     */
    @org.springframework.data.jpa.repository.Query(
        "SELECT la FROM LaunchAppointment la " +
        "JOIN FETCH la.collaborator " +
        "JOIN FETCH la.noteIndicator ni " +
        "WHERE ni.appointmentDate BETWEEN :start AND :end"
    )
    List<LaunchAppointment> findAllWithCollaboratorByPeriod(
            @org.springframework.data.repository.query.Param("start") LocalDate start,
            @org.springframework.data.repository.query.Param("end") LocalDate end);

    /**
     * Busca lançamentos de um colaborador específico em um período.
     * Filtra no banco em vez de carregar tudo na memória.
     */
    @org.springframework.data.jpa.repository.Query(
        "SELECT la FROM LaunchAppointment la " +
        "JOIN FETCH la.noteIndicator ni " +
        "WHERE la.collaborator.id = :collaboratorId " +
        "AND ni.appointmentDate BETWEEN :start AND :end"
    )
    List<LaunchAppointment> findByCollaboratorAndPeriod(
            @org.springframework.data.repository.query.Param("collaboratorId") Long collaboratorId,
            @org.springframework.data.repository.query.Param("start") LocalDate start,
            @org.springframework.data.repository.query.Param("end") LocalDate end);
}
