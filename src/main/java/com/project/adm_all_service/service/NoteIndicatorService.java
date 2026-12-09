package com.project.adm_all_service.service;

import com.project.adm_all_service.dtos.request.LaunchAppointmentRequestDto;
import com.project.adm_all_service.dtos.request.LaunchAppointmentUpdateDto;
import com.project.adm_all_service.dtos.request.NoteIndicatorRequestDto;
import com.project.adm_all_service.dtos.request.NoteIndicatorUpdateDto;
import com.project.adm_all_service.dtos.response.NoteIndicatorResponseDto;
import com.project.adm_all_service.enums.Fortnight;
import com.project.adm_all_service.enums.StatusLaunch;
import com.project.adm_all_service.exception.BusinessException;
import com.project.adm_all_service.exception.ResourceNotFoundException;
import com.project.adm_all_service.mapper.LaunchAppointmentMapper;
import com.project.adm_all_service.mapper.NoteIndicatorMapper;
import com.project.adm_all_service.model.*;
import com.project.adm_all_service.repository.*;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class NoteIndicatorService {

    private static final String DOUBLE_SHIFT_ONLY_PRESENCE_MESSAGE =
            "O colaborador \"%s\" possui mais de um apontamento nesta data (dobra). "
                    + "Todos os apontamentos da dobra devem ser de presença.";

    private final AppointmentPeriodService appointmentPeriodService;
    private final NoteIndicatorRepository noteIndicatorRepository;
    private final CityRepository cityRepository;
    private final EnterpriseRepository enterpriseRepository;
    private final CollaboratorRepository collaboratorRepository;
    private final LaunchAppointmentRepository launchAppointmentRepository;
    private final DoubleShiftService doubleShiftService;


    public NoteIndicatorService(AppointmentPeriodService appointmentPeriodService, NoteIndicatorRepository noteIndicatorRepository, CityRepository cityRepository, EnterpriseRepository enterpriseRepository, CollaboratorRepository collaboratorRepository, LaunchAppointmentRepository launchAppointmentRepository, DoubleShiftService doubleShiftService) {
        this.appointmentPeriodService = appointmentPeriodService;
        this.noteIndicatorRepository = noteIndicatorRepository;
        this.cityRepository = cityRepository;
        this.enterpriseRepository = enterpriseRepository;
        this.collaboratorRepository = collaboratorRepository;
        this.launchAppointmentRepository = launchAppointmentRepository;
        this.doubleShiftService = doubleShiftService;
    }

    @Transactional
    public NoteIndicatorResponseDto create(NoteIndicatorRequestDto noteIndicatorRequestDto, User user){

        //Buscar a cidade
        City city = cityRepository.findById(noteIndicatorRequestDto.cityId())
                .orElseThrow(()-> new ResourceNotFoundException("Cidade não encontrada."));

        //Buscar a empresa
        Enterprise enterprise = enterpriseRepository.findById(noteIndicatorRequestDto.enterpriseId())
                .orElseThrow(()-> new ResourceNotFoundException("Empresa não encontrada."));

        validateFortnight(noteIndicatorRequestDto.appointmentDate(), noteIndicatorRequestDto.fortnight());

        validateAppointmentDeadline(noteIndicatorRequestDto.appointmentDate());

        AppointmentPeriod appointmentPeriod =
                appointmentPeriodService.findOrCreate(
                        noteIndicatorRequestDto.appointmentDate(),
                        noteIndicatorRequestDto.fortnight());

       //Instancia a classe utilizando o Mapper
        NoteIndicator noteIndicator = NoteIndicatorMapper.toEntity(city, enterprise,user,appointmentPeriod,noteIndicatorRequestDto.appointmentDate());

        // Verifica se já existe um NoteIndicator persistido para esta empresa na data informada:
        // se existir, novos apontamentos (inclusive dobra na mesma empresa) devem usar o update do apontamento existente.
        boolean companyAlreadyHasDayLaunch = noteIndicatorRequestDto.launchAppointments().stream()
                .map(LaunchAppointmentRequestDto::collaboratorId)
                .distinct()
                .map(collabId -> collaboratorRepository.findById(collabId)
                        .orElseThrow(() -> new ResourceNotFoundException("Colaborador não encontrado.")))
                .anyMatch(collab -> launchAppointmentRepository
                        .existsByCollaboratorAndNoteIndicatorAppointmentDateAndNoteIndicatorEnterprise(
                                collab,
                                noteIndicatorRequestDto.appointmentDate(),
                                enterprise));

        if (companyAlreadyHasDayLaunch) {
            throw new BusinessException(
                    "Já existe um apontamento registrado nesta empresa para esta data. Edite o apontamento existente para adicionar a dobra.");
        }

        // O mesmo colaborador pode aparecer mais de uma vez na mesma requisição (dobra na mesma empresa).
        for (LaunchAppointmentRequestDto launchDto : noteIndicatorRequestDto.launchAppointments()) {

            Collaborator collaborator = collaboratorRepository.findById(launchDto.collaboratorId())
                    .orElseThrow(() -> new ResourceNotFoundException("Colaborador não encontrado."));

            LaunchAppointment launchAppointment = LaunchAppointmentMapper.toEntity(launchDto, collaborator);
            launchAppointment.setNoteIndicator(noteIndicator);
            noteIndicator.getLaunchAppointments().add(launchAppointment);
        }

        validateDoubleShiftStatuses(noteIndicator.getLaunchAppointments());

        NoteIndicator saved = noteIndicatorRepository.save(noteIndicator);

        return toDtoWithDoubleShifts(saved);
    }


    //Listar todos por paginação
    @Transactional(readOnly = true)
    public Page<NoteIndicatorResponseDto> findAll(int page, int size){
        Pageable pageable = PageRequest.of(page, size);

        Page<NoteIndicator> noteIndicators = noteIndicatorRepository.findAll(pageable);
        Set<DoubleShiftKey> doubleShifts = findDoubleShifts(noteIndicators.getContent());

        return noteIndicators.map(noteIndicator -> NoteIndicatorMapper.toDto(noteIndicator, doubleShifts));

    }
    
    // Filtrar apontamentos por empresa, cidade e datas
    @Transactional(readOnly = true)
    public List<NoteIndicatorResponseDto> filter(Long enterpriseId, Long cityId, LocalDate start, LocalDate end) {
        List<NoteIndicator> noteIndicators = noteIndicatorRepository
                .findByEnterprise_IdAndCity_IdAndAppointmentDateBetween(enterpriseId, cityId, start, end);

        // Dobras são consultadas em todas as empresas do período, não só na filtrada
        Set<DoubleShiftKey> doubleShifts = doubleShiftService.findByPeriod(start, end);

        return noteIndicators.stream()
                .map(noteIndicator -> NoteIndicatorMapper.toDto(noteIndicator, doubleShifts))
                .collect(Collectors.toList());
    }

    //Buscar por id
    @Transactional(readOnly = true)
    public NoteIndicatorResponseDto findById(Long id) {

        NoteIndicator noteIndicato = noteIndicatorRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Apontamento não encontrado."));

        return toDtoWithDoubleShifts(noteIndicato);
    }

    //Deletar - Ao excluir um NoteIndicator, todos os seus LaunchAppointment serão excluídos automaticamente.
    public void delete(Long id){

        NoteIndicator noteIndicator = noteIndicatorRepository.findById(id)
                .orElseThrow(()-> new ResourceNotFoundException("Apontamento não encontrado."));

        noteIndicatorRepository.delete(noteIndicator);
    }

    //Atualizar
    @Transactional
    public NoteIndicatorResponseDto update(
            Long id,
            NoteIndicatorUpdateDto dto) {

        // JOIN FETCH garante que os LaunchAppointments estejam carregados e gerenciados
        // pelo contexto de persistência, permitindo que o dirty-checking do Hibernate
        // detecte as alterações e faça o flush automaticamente ao final da transação.
        NoteIndicator noteIndicator = noteIndicatorRepository.findWithLaunchAppointmentsById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException("Apontamento não encontrado."));

        // Mapa dos lançamentos existentes indexado pelo ID para lookup O(1)
        Map<Long, LaunchAppointment> launchesById =
                noteIndicator.getLaunchAppointments()
                        .stream()
                        .collect(Collectors.toMap(
                                LaunchAppointment::getId,
                                Function.identity()
                        ));

        removeLaunches(noteIndicator, launchesById, dto.removedLaunchIds());

        for (LaunchAppointmentUpdateDto launchDto : dto.launchAppointments()) {

            if (launchDto.id() != null) {
                // CASO 1: Atualizar lançamento existente
                updateExistingLaunch(launchesById, launchDto);
            } else {
                // CASO 2: Novo lançamento — colaborador adicionado à empresa após a criação
                // do NoteIndicator ou apontamento extra do mesmo colaborador (dobra)
                addNewLaunch(noteIndicator, launchDto);
            }
        }

        validateDoubleShiftStatuses(noteIndicator.getLaunchAppointments());

        NoteIndicator saved = noteIndicatorRepository.save(noteIndicator);

        return toDtoWithDoubleShifts(saved);
    }

    // Remove os lançamentos informados (orphanRemoval exclui do banco)
    private void removeLaunches(NoteIndicator noteIndicator,
                                Map<Long, LaunchAppointment> launchesById,
                                List<Long> removedLaunchIds) {
        if (removedLaunchIds == null) {
            return;
        }
        for (Long launchId : removedLaunchIds) {
            LaunchAppointment launch = launchesById.remove(launchId);
            if (launch == null) {
                throw new ResourceNotFoundException("Lançamento não encontrado: " + launchId);
            }
            noteIndicator.getLaunchAppointments().remove(launch);
        }
    }

    private void updateExistingLaunch(Map<Long, LaunchAppointment> launchesById,
                                      LaunchAppointmentUpdateDto launchDto) {
        LaunchAppointment launch = launchesById.get(launchDto.id());

        if (launch == null) {
            throw new ResourceNotFoundException("Lançamento não encontrado: " + launchDto.id());
        }

        launch.setStatusLaunch(launchDto.statusLaunch());
        launch.setOvertime(launchDto.overtime());
        launch.setObservation(launchDto.observation());
    }

    private void addNewLaunch(NoteIndicator noteIndicator, LaunchAppointmentUpdateDto launchDto) {
        if (launchDto.collaboratorId() == null) {
            throw new BusinessException("collaboratorId é obrigatório para novos lançamentos.");
        }

        Collaborator collaborator = collaboratorRepository.findById(launchDto.collaboratorId())
                .orElseThrow(() -> new ResourceNotFoundException("Colaborador não encontrado."));

        LaunchAppointment newLaunch = new LaunchAppointment();
        newLaunch.setCollaborator(collaborator);
        newLaunch.setStatusLaunch(launchDto.statusLaunch());
        newLaunch.setOvertime(launchDto.overtime());
        newLaunch.setObservation(launchDto.observation());
        newLaunch.setNoteIndicator(noteIndicator);
        noteIndicator.getLaunchAppointments().add(newLaunch);
    }

    /**
     * Regra da dobra: quando o colaborador tem mais de um lançamento no mesmo apontamento,
     * todos precisam ser de presença (não faz sentido uma falta "extra" no mesmo dia).
     */
    private void validateDoubleShiftStatuses(Collection<LaunchAppointment> launches) {
        Map<Long, List<LaunchAppointment>> byCollaborator = launches.stream()
                .collect(Collectors.groupingBy(la -> la.getCollaborator().getId()));

        byCollaborator.values().forEach(collaboratorLaunches -> {
            boolean hasNonPresence = collaboratorLaunches.stream()
                    .anyMatch(la -> la.getStatusLaunch() != StatusLaunch.PRESENCE);
            if (collaboratorLaunches.size() > 1 && hasNonPresence) {
                String collaboratorName = collaboratorLaunches.get(0).getCollaborator().getName();
                throw new BusinessException(
                        String.format(DOUBLE_SHIFT_ONLY_PRESENCE_MESSAGE, collaboratorName));
            }
        });
    }

    private NoteIndicatorResponseDto toDtoWithDoubleShifts(NoteIndicator noteIndicator) {
        return NoteIndicatorMapper.toDto(noteIndicator, findDoubleShifts(List.of(noteIndicator)));
    }

    // Busca as dobras (em todas as empresas) no intervalo de datas coberto pelos apontamentos
    private Set<DoubleShiftKey> findDoubleShifts(List<NoteIndicator> noteIndicators) {
        if (noteIndicators.isEmpty()) {
            return Set.of();
        }
        LocalDate start = noteIndicators.stream()
                .map(NoteIndicator::getAppointmentDate)
                .min(Comparator.naturalOrder())
                .orElseThrow();
        LocalDate end = noteIndicators.stream()
                .map(NoteIndicator::getAppointmentDate)
                .max(Comparator.naturalOrder())
                .orElseThrow();
        return doubleShiftService.findByPeriod(start, end);
    }


    //Método que realiza a validação da quinzena
    private void validateFortnight(
            LocalDate appointmentDate,
            Fortnight fortnight) {

        if (appointmentDate.getDayOfMonth() <= 15 &&
                fortnight != Fortnight.FIRST) {

            throw new BusinessException(
                    "A data informada pertence à primeira quinzena.");
        }

        if (appointmentDate.getDayOfMonth() >= 16 &&
                fortnight != Fortnight.SECOND) {

            throw new BusinessException(
                    "A data informada pertence à segunda quinzena.");
        }
    }


   //Método que valida o prazo da quinzena
    // Permite lançar na quinzena atual e na quinzena imediatamente anterior.
    private void validateAppointmentDeadline(LocalDate appointmentDate) {

        LocalDate today = LocalDate.now();

        // Calcula os limites da quinzena atual e da anterior com base na data de hoje
        LocalDate currentFortnightStart;
        LocalDate currentFortnightEnd;
        LocalDate previousFortnightStart;
        LocalDate previousFortnightEnd;

        if (today.getDayOfMonth() <= 15) {
            // Hoje está na 1ª quinzena do mês atual
            currentFortnightStart = LocalDate.of(today.getYear(), today.getMonth(), 1);
            currentFortnightEnd   = LocalDate.of(today.getYear(), today.getMonth(), 15);
            // Quinzena anterior = 2ª quinzena do mês passado
            YearMonth lastMonth = YearMonth.from(today).minusMonths(1);
            previousFortnightStart = LocalDate.of(lastMonth.getYear(), lastMonth.getMonth(), 16);
            previousFortnightEnd   = lastMonth.atEndOfMonth();
        } else {
            // Hoje está na 2ª quinzena do mês atual
            currentFortnightStart = LocalDate.of(today.getYear(), today.getMonth(), 16);
            currentFortnightEnd   = YearMonth.from(today).atEndOfMonth();
            // Quinzena anterior = 1ª quinzena do mês atual
            previousFortnightStart = LocalDate.of(today.getYear(), today.getMonth(), 1);
            previousFortnightEnd   = LocalDate.of(today.getYear(), today.getMonth(), 15);
        }

        boolean isInCurrentFortnight  = !appointmentDate.isBefore(currentFortnightStart)  && !appointmentDate.isAfter(currentFortnightEnd);
        boolean isInPreviousFortnight = !appointmentDate.isBefore(previousFortnightStart) && !appointmentDate.isAfter(previousFortnightEnd);

        if (!isInCurrentFortnight && !isInPreviousFortnight) {
            throw new BusinessException(
                    "O prazo para lançamento desta quinzena foi encerrado.");
        }
    }
}
