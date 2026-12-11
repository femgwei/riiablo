package com.riiablo.presentation.component;

import com.artemis.Component;
import com.artemis.annotations.Transient;

/** Local corpse-burst residue; never synchronized or used for combat. */
@Transient
public class CorpseFragment extends Component {
  public double time;
  public int lifetimeFrames;
}
