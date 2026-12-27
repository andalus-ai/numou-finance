package tech.kayys.numou.accounting.interfaces.producer;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import tech.kayys.numou.accounting.application.ap.ApInvoiceService;
import tech.kayys.numou.accounting.application.ap.ApRequestContextProvider;
import tech.kayys.numou.accounting.application.ap.ApInvoiceAuthorizationPort;
import tech.kayys.numou.accounting.application.api.command.*;
import tech.kayys.numou.accounting.application.api.query.*;
import tech.kayys.numou.accounting.application.ar.ArInvoiceService;
import tech.kayys.numou.accounting.receivables.application.InvoiceService;
import tech.kayys.numou.accounting.receivables.application.PaymentService;
import tech.kayys.numou.accounting.receivables.repository.InvoiceRepository;
import tech.kayys.numou.accounting.receivables.repository.PaymentRepository;
import tech.kayys.numou.accounting.application.compliance.ComplianceRulePipeline;
import tech.kayys.numou.accounting.application.cost.CostAccountingService;
import tech.kayys.numou.accounting.application.cqrs.*;
import tech.kayys.numou.accounting.application.document.DocumentService;
import tech.kayys.numou.accounting.application.document.DocumentStorage;
import tech.kayys.numou.accounting.application.document.InMemoryDocumentStorage;
import tech.kayys.numou.accounting.application.handler.*;
import tech.kayys.numou.accounting.application.hardening.AuditTrailService;
import tech.kayys.numou.accounting.application.hardening.IdempotencyGuard;
import tech.kayys.numou.accounting.application.hardening.SoDEnforcer;
import tech.kayys.numou.accounting.application.mdm.MasterDataService;
import tech.kayys.numou.accounting.application.outbox.OutboxRepository;
import tech.kayys.numou.accounting.application.port.AccountRepository;
import tech.kayys.numou.accounting.application.port.FiscalPeriodRepository;
import tech.kayys.numou.accounting.application.port.FixedAssetRepository;
import tech.kayys.numou.accounting.application.port.JournalEntryRepository;
import tech.kayys.numou.accounting.application.port.JournalPostingUnitOfWork;
import tech.kayys.numou.accounting.application.port.ReversalApprovalRepository;
import tech.kayys.numou.accounting.application.port.ReversalAuthorizationPort;
import tech.kayys.numou.accounting.application.port.ReversalApprovalPolicyPort;
import tech.kayys.numou.accounting.application.projection.ProjectionRegistry;
import tech.kayys.numou.accounting.application.projection.TrialBalanceProjection;
import tech.kayys.numou.accounting.application.rule.DeclarativeRuleEngine;
import tech.kayys.numou.accounting.application.service.*;
import java.time.Clock;
import tech.kayys.numou.accounting.application.tax.TaxService;
import tech.kayys.numou.accounting.application.workflow.gamelan.GamelanWorkflowClient;
import tech.kayys.numou.accounting.application.workflow.gamelan.InMemoryGamelanWorkflowAdapter;
import tech.kayys.numou.accounting.application.workflow.WorkflowEngine;
import tech.kayys.numou.accounting.application.close.CloseValidationEngine;
import tech.kayys.numou.accounting.application.close.FinancialCloseService;
import tech.kayys.numou.accounting.application.close.PeriodLockEngine;
import tech.kayys.numou.accounting.application.fund.FundAccountingService;
import tech.kayys.numou.accounting.application.islamic.IslamicFinanceService;
import tech.kayys.numou.accounting.application.islamic.ZakatEngine;
import tech.kayys.numou.accounting.application.quality.QualityService;
import tech.kayys.numou.accounting.application.maintenance.MaintenanceService;
import tech.kayys.numou.accounting.application.legal.LegalService;
import tech.kayys.numou.accounting.application.risk.RiskService;
import tech.kayys.numou.accounting.application.audit.InternalAuditService;
import tech.kayys.numou.accounting.consolidation.*;
import tech.kayys.numou.accounting.domain.ap.VendorInvoiceRepository;
import tech.kayys.numou.accounting.receivables.infrastructure.InMemoryCustomerInvoiceRepository;

@ApplicationScoped
public class AccountingServiceProducer {

    @Produces
    @ApplicationScoped
    public AccountingComplianceEngine complianceEngine() {
        return new AccountingComplianceEngine();
    }

    @Produces
    @ApplicationScoped
    public ComplianceRulePipeline complianceRulePipeline() {
        return new ComplianceRulePipeline();
    }

    @Produces
    @ApplicationScoped
    public ProjectionRegistry projectionRegistry() {
        ProjectionRegistry registry = new ProjectionRegistry();
        registry.register(new TrialBalanceProjection());
        return registry;
    }

    @Produces
    @ApplicationScoped
    public CommandBus commandBus(
            JournalEntryRepository journalRepo,
            AccountRepository accountRepo,
            OutboxRepository outboxRepo,
            ProjectionRegistry projectionRegistry,
            JournalPostingService postingService,
            ReversalApprovalApplicationService reversalApprovalService
    ) {
        DefaultCommandBus bus = new DefaultCommandBus();
        bus.registerHandler(PostJournalEntryCommand.class, new PostJournalEntryHandler(postingService));
        bus.registerHandler(ApproveJournalEntryCommand.class, new ApproveJournalEntryHandler(journalRepo, outboxRepo));
        bus.registerHandler(RequestReversalApprovalCommand.class,
                new RequestReversalApprovalHandler(reversalApprovalService));
        bus.registerHandler(ApproveReversalApprovalCommand.class,
                new ApproveReversalApprovalHandler(reversalApprovalService));
        bus.registerHandler(ExecuteApprovedReversalCommand.class,
                new ExecuteApprovedReversalHandler(reversalApprovalService));
        bus.registerHandler(CreateAccountCommand.class, new CreateAccountHandler(accountRepo, outboxRepo));
        return bus;
    }

    @Produces
    @ApplicationScoped
    public QueryBus queryBus(AccountRepository accountRepo) {
        DefaultQueryBus bus = new DefaultQueryBus();
        FinancialReportingService reporting = new FinancialReportingService(accountRepo);
        bus.registerHandler(GetTrialBalanceQuery.class, new ReportingQueryHandlers.TrialBalanceHandler(reporting));
        bus.registerHandler(GetBalanceSheetQuery.class, new ReportingQueryHandlers.BalanceSheetHandler(reporting));
        bus.registerHandler(GetIncomeStatementQuery.class, new ReportingQueryHandlers.IncomeStatementHandler(reporting));
        bus.registerHandler(GetCashFlowQuery.class, new ReportingQueryHandlers.CashFlowHandler(reporting));
        return bus;
    }

    @Produces
    @ApplicationScoped
    public JournalPostingService journalPostingService(
            FiscalPeriodRepository periodRepo,
            JournalPostingUnitOfWork postingUnitOfWork,
            AccountingComplianceEngine complianceEngine,
            ComplianceRulePipeline rulePipeline
    ) {
        return new JournalPostingService(periodRepo, postingUnitOfWork, complianceEngine, rulePipeline);
    }

    @Produces
    @ApplicationScoped
    public GeneralLedgerService generalLedgerService(JournalPostingService postingService) {
        return new GeneralLedgerService(postingService);
    }

    @Produces
    @ApplicationScoped
    public ReversalApprovalApplicationService reversalApprovalApplicationService(
            JournalEntryRepository journalRepo,
            ReversalApprovalRepository approvalRepo,
            JournalPostingUnitOfWork postingUnitOfWork,
            ReversalAuthorizationPort authorization,
            ReversalApprovalPolicyPort policy
    ) {
        return new ReversalApprovalApplicationService(journalRepo, approvalRepo, postingUnitOfWork,
                authorization, policy, Clock.systemUTC());
    }

    @Produces
    @ApplicationScoped
    public FiscalPeriodService fiscalPeriodService(
            FiscalPeriodRepository periodRepo,
            AccountRepository accountRepo,
            JournalEntryRepository journalRepo
    ) {
        return new FiscalPeriodService(periodRepo, accountRepo, journalRepo);
    }

    @Produces
    @ApplicationScoped
    public AssetDepreciationService depreciationService(
            FixedAssetRepository assetRepo,
            JournalEntryRepository journalRepo
    ) {
        return new AssetDepreciationService(assetRepo, journalRepo);
    }

    @Produces
    @ApplicationScoped
    public FinancialReportingService reportingService(AccountRepository accountRepo) {
        return new FinancialReportingService(accountRepo);
    }

    // --- Accounts Payable & Receivable ---

    @Produces
    @ApplicationScoped
    public ApInvoiceService apInvoiceService(VendorInvoiceRepository vendorRepo,
                                             ApRequestContextProvider contextProvider,
                                             ApInvoiceAuthorizationPort authorization) {
        return new ApInvoiceService(vendorRepo, contextProvider, authorization);
    }

    @Produces
    @ApplicationScoped
    public InMemoryCustomerInvoiceRepository customerInvoiceRepository() {
        return new InMemoryCustomerInvoiceRepository();
    }

    @Produces
    @ApplicationScoped
    public ArInvoiceService arInvoiceService(InMemoryCustomerInvoiceRepository invoiceRepo) {
        return new ArInvoiceService(invoiceRepo);
    }

    @Produces
    @ApplicationScoped
    public InvoiceService receivablesInvoiceService(InvoiceRepository invoiceRepo) {
        return new InvoiceService(invoiceRepo);
    }

    @Produces
    @ApplicationScoped
    public PaymentService receivablesPaymentService(InvoiceRepository invoiceRepo, PaymentRepository paymentRepo) {
        return new PaymentService(invoiceRepo, paymentRepo);
    }

    // --- Workflow & Rules Engines ---

    @Produces
    @ApplicationScoped
    public WorkflowEngine workflowEngine() {
        return new WorkflowEngine();
    }

    @Produces
    @ApplicationScoped
    public GamelanWorkflowClient gamelanWorkflowClient() {
        return new InMemoryGamelanWorkflowAdapter();
    }

    @Produces
    @ApplicationScoped
    public DeclarativeRuleEngine declarativeRuleEngine() {
        return new DeclarativeRuleEngine();
    }

    // --- Hardening & Governance ---

    @Produces
    @ApplicationScoped
    public IdempotencyGuard idempotencyGuard() {
        return new IdempotencyGuard();
    }

    @Produces
    @ApplicationScoped
    public SoDEnforcer sodEnforcer() {
        return new SoDEnforcer();
    }

    @Produces
    @ApplicationScoped
    public AuditTrailService auditTrailService() {
        return new AuditTrailService();
    }

    // --- Strategic Business Platforms ---

    @Produces
    @ApplicationScoped
    public DocumentStorage documentStorage() {
        return new InMemoryDocumentStorage();
    }

    @Produces
    @ApplicationScoped
    public DocumentService documentService(DocumentStorage storage) {
        return new DocumentService(storage);
    }

    @Produces
    @ApplicationScoped
    public MasterDataService masterDataService() {
        return new MasterDataService();
    }

    @Produces
    @ApplicationScoped
    public CostAccountingService costAccountingService() {
        return new CostAccountingService();
    }

    @Produces
    @ApplicationScoped
    public TaxService taxService() {
        return new TaxService();
    }

    // --- Financial Close Orchestration ---

    @Produces
    @ApplicationScoped
    public CloseValidationEngine closeValidationEngine() {
        return new CloseValidationEngine();
    }

    @Produces
    @ApplicationScoped
    public PeriodLockEngine periodLockEngine() {
        return new PeriodLockEngine();
    }

    @Produces
    @ApplicationScoped
    public FinancialCloseService financialCloseService(CloseValidationEngine validationEngine, PeriodLockEngine lockEngine) {
        return new FinancialCloseService(validationEngine, lockEngine);
    }

    // --- Fund & Grant Accounting ---

    @Produces
    @ApplicationScoped
    public FundAccountingService fundAccountingService() {
        return new FundAccountingService();
    }

    // --- Islamic Finance & Zakat ---

    @Produces
    @ApplicationScoped
    public ZakatEngine zakatEngine() {
        return new ZakatEngine();
    }

    @Produces
    @ApplicationScoped
    public IslamicFinanceService islamicFinanceService(ZakatEngine zakatEngine) {
        return new IslamicFinanceService(zakatEngine);
    }

    // --- Advanced Multi-Entity Consolidation ---

    @Produces
    @ApplicationScoped
    public OwnershipEngine ownershipEngine() {
        return new OwnershipEngine();
    }

    @Produces
    @ApplicationScoped
    public TranslationEngine translationEngine() {
        return new TranslationEngine();
    }

    @Produces
    @ApplicationScoped
    public MinorityInterestEngine minorityInterestEngine() {
        return new MinorityInterestEngine();
    }

    @Produces
    @ApplicationScoped
    public ConsolidationService consolidationService() {
        return new ConsolidationService();
    }

    // --- Quality, CAPA & Maintenance ---

    @Produces
    @ApplicationScoped
    public QualityService qualityService() {
        return new QualityService();
    }

    @Produces
    @ApplicationScoped
    public MaintenanceService maintenanceService() {
        return new MaintenanceService();
    }

    // --- Legal & Risk ---

    @Produces
    @ApplicationScoped
    public LegalService legalService() {
        return new LegalService();
    }

    @Produces
    @ApplicationScoped
    public RiskService riskService() {
        return new RiskService();
    }

    // --- Internal Audit ---

    @Produces
    @ApplicationScoped
    public InternalAuditService internalAuditService() {
        return new InternalAuditService();
    }
}
