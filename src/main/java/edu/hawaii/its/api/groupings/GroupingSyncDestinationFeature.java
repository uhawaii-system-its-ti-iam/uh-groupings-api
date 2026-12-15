package edu.hawaii.its.api.groupings;

import com.fasterxml.jackson.annotation.JsonProperty;

public class GroupingSyncDestinationFeature {
    private String name;
    private String description;
    private String tooltip;
    private boolean hidden;
    private boolean enabled;
    private boolean protectedFeature;
    private String protectedTooltip;
    private String disableWarning;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getTooltip() {
        return tooltip;
    }

    public void setTooltip(String tooltip) {
        this.tooltip = tooltip;
    }

    public Boolean getHidden() {
        return hidden;
    }

    public void setHidden(Boolean hidden) {
        this.hidden = hidden;
    }

    public Boolean getEnabled() {
        return enabled;
    }

    public void setEnabled(Boolean enabled) {
        this.enabled = enabled;
    }

    @JsonProperty("protected")
    public Boolean getProtectedFeature() {
        return protectedFeature;
    }

    @JsonProperty("protected")
    public void setProtectedFeature(Boolean protectedFeature) {
        this.protectedFeature = protectedFeature;
    }

    @JsonProperty("protected-tooltip")
    public String getProtectedTooltip() {
        return protectedTooltip;
    }

    @JsonProperty("protected-tooltip")
    public void setProtectedTooltip(String protectedTooltip) {
        this.protectedTooltip = protectedTooltip;
    }

    @JsonProperty("disable-warning")
    public String getDisableWarning() {
        return disableWarning;
    }

    @JsonProperty("disable-warning")
    public void setDisableWarning(String disableWarning) {
        this.disableWarning = disableWarning;
    }
}

