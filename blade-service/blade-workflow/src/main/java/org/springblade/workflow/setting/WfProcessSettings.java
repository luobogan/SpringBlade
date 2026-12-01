package org.springblade.workflow.setting;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 流程级设置聚合模型。
 *
 * <p>对齐 E9 路径设置的 6 组流程级配置；每组分别落在
 * {@code wf_process_definition} 的独立 JSON 列中，解析与默认值由
 * {@link WfProcessSettingResolver} 统一负责。</p>
 */
@Data
public class WfProcessSettings {

    private FunctionSettings function = new FunctionSettings();
    private RemindSettings remind = new RemindSettings();
    private AnnexSettings annex = new AnnexSettings();
    private OpinionSettings opinion = new OpinionSettings();
    private CustomPageSettings customPage = new CustomPageSettings();
    private AdvancedSettings advanced = new AdvancedSettings();

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class FunctionSettings {
        private Boolean isMgms;
        private Boolean defaultName;
        private Integer titleSet;
        private String titleField;
        private String titlecustemp;
        private Boolean enableWaterMark;
        private Integer waterMarkType;
        private String applicationRange;
        private Boolean isCust;
        private Boolean multiSubmit;
        private Integer submitType;
        private List<String> submitNodes = new ArrayList<>();
        private Boolean isShared;
        private Boolean isForwardRights;
        private Boolean prohibitBatchForward;
        private Boolean isModifyLog;
        private Boolean isShowModifyLog;
        private Boolean docRightByOperator;
        private Boolean docRightByHrmResource;
        private Integer hrmConditionShowSet;
        private String newDocPath;
        private Boolean isImportDetailSwitch;
        private Integer isImportDetail;
        private Boolean isImportWf;
        private Boolean importReadOnlyField;
        private List<String> fieldNotImport = new ArrayList<>();
        private List<String> noSynFields = new ArrayList<>();
        private Boolean specialApproval;
        private String sapSource;
        private Boolean showDelButtonByReject;
        private Boolean isAutoApprove;
        private String autoApproveScope;
        private Boolean isAutoCommit;
        private String autoCommitAction;
        private Boolean autoFlowRequestlogTrail;
        private Boolean isAutoRemark;
        private Boolean isOnlyOneAutoApprove;
        private Boolean isOpenCommunication;
        private Boolean isShowSignCommunicate;
        private Boolean isExpendCommunicate;
        private Boolean isEMailApprove;
        private String approveSetting;
        private Integer emailNodeScope;
        private String emailNodeSetting;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class RemindSettings {
        private Boolean workflowRemind;
        private Integer defaultRemindType;
        private Integer alterRemindNodesType;
        private Boolean isShowChart;
        private String showChartUrl;
        private String mobileUrl;
        private Boolean stopInChart;
        private String errorRemind;
        private Boolean needSubmitConfirm;
        private String afterSubmitContent;
        private String defaultRemindUser;
        private String errorRemindUser;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class AnnexSettings {
        private Boolean uploadEnabled;
        private Boolean onlyCreatorDelete;
        private Boolean deleteWithInstance;
        private Boolean prohibitBatchDownload;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class OpinionSettings {
        /** desc=倒序 asc=正序 */
        private String displayOrder;
        private String opinionSource;
        private Boolean blockRelatedRequestOpinion;
        private Boolean allowSharedOpinion;
        private Boolean allowDocLink;
        private Boolean allowRequestLink;
        private Boolean allowUpload;
        private String uploadDir;
        /** before/after */
        private String insertPosition;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class CustomPageSettings {
        private Boolean enabled;
        private String pagePath;
        /** js/css/jsp */
        private String resourceType;
        private String remark;
    }

    /**
     * 高级设置采用强类型常用字段 + {@code extras} 扩展位。
     *
     * <p>流程编号、督办、报表、签批等已有 odoc 模块配置，统一通过 extras 保存入口参数，
     * 运行时仍由既有模块执行，避免第二套事实源。</p>
     */
    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class AdvancedSettings {
        private Boolean forceRecallEnabled;
        private Boolean forceInterveneEnabled;
        private Map<String, Object> specialOperates = new HashMap<>();
        private Map<String, Object> plan = new HashMap<>();
        private Map<String, Object> number = new HashMap<>();
        private Map<String, Object> supervise = new HashMap<>();
        private Map<String, Object> createDoc = new HashMap<>();
        private Map<String, Object> subflow = new HashMap<>();
        private Map<String, Object> displayLinkage = new HashMap<>();
        private Map<String, Object> fieldLinkage = new HashMap<>();
        private Map<String, Object> fieldGroup = new HashMap<>();
        private Map<String, Object> fieldShowName = new HashMap<>();
        private Map<String, Object> rowFieldRule = new HashMap<>();
        private Map<String, Object> columnFieldRule = new HashMap<>();
        private Map<String, Object> saveAsDoc = new HashMap<>();
        private Map<String, Object> toSchedule = new HashMap<>();
        private Map<String, Object> browseData = new HashMap<>();
        private Map<String, Object> customReport = new HashMap<>();
        private Map<String, Object> toData = new HashMap<>();
        private Map<String, Object> onlineSign = new HashMap<>();
        private Map<String, Object> encryptShare = new HashMap<>();
        /** E9 独立 pathSet 路由对应的流程级配置入口 */
        private Map<String, Object> superviseSet = new HashMap<>();
        private Map<String, Object> nodeSet = new HashMap<>();
        private Map<String, Object> addInOperate = new HashMap<>();
        private Map<String, Object> selectNextflow = new HashMap<>();
        private Map<String, Object> group = new HashMap<>();
        private Map<String, Object> operatorSet = new HashMap<>();
        private Map<String, Object> formLog = new HashMap<>();
        private Map<String, Object> nodeMore = new HashMap<>();
        private Map<String, Object> formContent = new HashMap<>();
        private Map<String, Object> newShowTemplate = new HashMap<>();
        private Map<String, Object> linkAgeViewAttr = new HashMap<>();
        private Map<String, Object> workflowPlan = new HashMap<>();
        private Map<String, Object> workflowToMode = new HashMap<>();
        private Map<String, Object> workflowToDoc = new HashMap<>();
        private Map<String, Object> functionManager = new HashMap<>();
        private Map<String, Object> numberSet = new HashMap<>();
        private Map<String, Object> browserData = new HashMap<>();
        private Map<String, Object> extras = new HashMap<>();
    }
}
